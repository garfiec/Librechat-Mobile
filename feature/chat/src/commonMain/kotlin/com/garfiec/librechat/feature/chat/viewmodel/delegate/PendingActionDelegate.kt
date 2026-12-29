package com.garfiec.librechat.feature.chat.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.ResumePinStore
import com.garfiec.librechat.core.data.repository.ResumeTurnPin
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.ToolApprovalDecisions
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.model.request.ChatResumeRequest
import com.garfiec.librechat.core.model.request.EphemeralAgent
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.request.withManualSkillsFlag
import com.garfiec.librechat.feature.chat.components.PAUSE_PANEL_AUTO_ADVANCE_DELAY_MS
import com.garfiec.librechat.feature.chat.components.PausePanelAutoAdvance
import com.garfiec.librechat.feature.chat.components.pausePanelActiveIndex
import com.garfiec.librechat.feature.chat.components.toAskPanelModel
import com.garfiec.librechat.feature.chat.util.AskAnswerDraft
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft
import com.garfiec.librechat.feature.chat.util.askFreeTextBudget
import com.garfiec.librechat.feature.chat.util.composeAskAnswer
import com.garfiec.librechat.feature.chat.util.isEphemeralAgentId
import com.garfiec.librechat.feature.chat.util.nextBlankQuestionIndex
import com.garfiec.librechat.feature.chat.util.nextUndecidedCallIndex
import com.garfiec.librechat.feature.chat.util.toResolution
import com.garfiec.librechat.feature.chat.util.toolBatchResolutions
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatRequestBuilder
import com.garfiec.librechat.feature.chat.viewmodel.PendingActionHandle
import com.garfiec.librechat.feature.chat.viewmodel.PendingActionWrites
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.garfiec.librechat.feature.chat.viewmodel.isResumeDenial
import com.garfiec.librechat.feature.chat.viewmodel.refusalErrorMarker
import com.garfiec.librechat.feature.chat.viewmodel.resumeDenialMarker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock

/**
 * Owns the human-in-the-loop pause (v0.8.8): holding the live [PendingAction] and resolving it
 * through `POST /api/agents/chat/resume`.
 *
 * A paused run is still the stream's owner — the SSE connection stays open and no `final` frame
 * arrives until the pause resolves — so this delegate never starts or ends a stream. It only
 * flips the pause fields; the resumed continuation flows back through the events
 * [StreamingManagerDelegate] is already collecting.
 *
 * **An `ask_user_question` answer typed into the composer falls under the same rule as a steer:
 * no path may lose it.** [ChatViewModel.sendDuringRun] clears the composer before posting, which
 * means the words exist nowhere else while the resume is in flight — so every way a
 * [submitAnswerFromComposer] can fail (rejection, transport error, or the pause being cleared out
 * from under the POST) hands them back through [restoreAnswer]. Panel submits ([submitAnswer],
 * [submitAnswers]) keep their words in `askAnswerDrafts` on the panel, and a pause that dies under
 * them (expiry, a run that ends) takes those drafts with it, except a failed resume that dismisses
 * the pause (404, or a 409 past expiry): the panel's typed text then goes to the composer too.
 * Tool decisions carry no prose and need none of this.
 */
class PendingActionDelegate(
    private val handle: PendingActionHandle,
    private val chatRepository: ChatRepository,
    private val requestBuilder: ChatRequestBuilder,
    /** Surfaces a resume rejection as user-facing copy; the raw server message is not localized. */
    private val resumeFailureMessage: (String?) -> String,
    /**
     * Copy for the one rejection the user cannot act on by retrying: the server recomputed the
     * request fingerprint and it did not match the run being resumed, so this client cannot
     * answer that pause at all. Distinct from [resumeFailureMessage] because the raw server text
     * ("Forbidden") tells the user nothing about what to do next.
     */
    private val fingerprintRejectedMessage: () -> String,
    /**
     * Puts an unresolved answer back in the composer. See the class KDoc: the composer is cleared
     * before the POST, so this is the only thing standing between a failed resume and lost words.
     */
    private val restoreAnswer: (String) -> Unit,
    /**
     * Carries the started-with config across ViewModel boundaries. The ViewModel that resolves a
     * pause is often not the one that started the run — a handed-off new chat, or reopening a
     * conversation — and neither can rebuild the config from the conversation record.
     */
    private val resumePinStore: ResumePinStore,
    /**
     * Copy for a pause that expired before it was answered ([PendingAction.expiresAt] passed).
     * Distinct from [resumeFailureMessage]: the server has finalized the run, so "try again" is
     * exactly the wrong advice — there is nothing left to answer.
     */
    private val pauseExpiredMessage: suspend () -> String,
    /** Copy for a resume the server answered 404: no paused generation is left to answer. */
    private val pauseGoneMessage: suspend () -> String,
    /** Injectable clock for the expiry check; production uses the system clock. */
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    /**
     * The turn config the paused run was STARTED with, not the one selected when the user decides.
     *
     * The resume route recomputes the request fingerprint (endpoint / endpointType / agent_id /
     * model / spec / promptPrefix / ephemeralAgent) and 403s anything that does not match the run
     * it is resuming. So this has to be the config that was actually sent, which is why it is
     * pinned from the send spec at stream start ([onTurnStarted]) rather than read off the UI:
     * a queued follow-up drains with the spec it was composed with, and everything the composer
     * feeds the fingerprint — model, tools, MCP servers — stays live while the run generates and
     * while the pause card waits for a decision.
     */
    private var pinnedTurn: PinnedTurnConfig? = null

    /** The live run's generation epoch; see [onGenerationEpoch]. */
    private var generationCreatedAt: Long? = null

    /**
     * The live run's generation epoch, for callers outside the resume path.
     *
     * A queued turn captures it as the boundary it follows, and the drain matches an admission's
     * reported boundary against it. Read it BEFORE [clear] on any teardown path — the epoch is
     * gone by the time the run's own end has finished unwinding.
     */
    val generationEpoch: Long? get() = generationCreatedAt

    /**
     * The action id whose resume POST is in flight.
     *
     * The POST outlives the run: it can return after the pause it resolves is gone and a NEWER
     * run has announced its own. Writing `pendingAction = null` then would wipe the new run's
     * live pause and strand it with no controls. This and the [epoch] the POST was issued under —
     * captured as a local, so a second POST cannot overwrite the first one's copy — are both
     * checked before the continuation touches shared state.
     */
    private var inFlightActionId: String? = null

    /** Bumped whenever the pause state is invalidated ([clear]), so a stale POST can tell. */
    private var epoch: Int = 0

    /** Dismisses the card when [PendingAction.expiresAt] passes; see [scheduleExpiry]. */
    private var expiryJob: Job? = null

    /**
     * The move a complete pick has scheduled; see [pickAskOption] and [pickToolDecision]. A newer
     * pick, moving to another item, a submit or the pause going away cancels it.
     */
    private val autoAdvance = AutoAdvanceSlot(handle.scope) { handle.state.isResolvingPendingAction }

    /**
     * The docked panel's editor state (ask answers or tool decisions) as [clear] found it, keyed
     * by the pause it belonged to.
     *
     * [clear] runs at every stream session boundary, including a reconnect into the SAME run —
     * and a reconnect is routine: backgrounding the app, or folding/unfolding a foldable (which
     * recreates the Activity and so pauses and resumes the screen). The sync frame or status read
     * then re-announces the very same pause, and without this the user's half-filled answers or
     * decisions would be gone. Restored only by a pause with the same action id; dropped once that pause
     * is resolved or expires.
     */
    private var retainedPanel: RetainedPanel? = null

    private data class RetainedPanel(
        val actionId: String,
        val askDrafts: Map<String, AskAnswerDraft>,
        val askActiveQuestionId: String?,
        val askCollapsed: Boolean,
        val toolDrafts: Map<String, ToolDecisionDraft>,
        val toolActiveCallId: String?,
        val toolCollapsed: Boolean,
    )

    private data class PinnedTurnConfig(
        val endpoint: String,
        val endpointType: String?,
        val agentId: String?,
        val model: String?,
        val spec: String?,
        /**
         * The `promptPrefix` ("Custom Instructions") the send POST carried at the TOP LEVEL of its
         * body, spread there out of the model-parameter payload
         * ([com.garfiec.librechat.core.data.repository.ChatPayloadBuilder.toBody]). The fingerprint
         * hashes the RAW body field, so it has to be read back from that same payload — reading the
         * live composer instead would pin whatever the sheet holds when the user decides.
         *
         * Null whenever the send omitted the key: nothing customized, or a wire key that is not
         * `promptPrefix` (bedrock-anthropic sends `system`, which the fingerprint does not cover).
         *
         */
        val promptPrefix: String?,
        val ephemeralAgent: EphemeralAgent?,
        val isTemporary: Boolean,
    ) {
        /**
         * The turn retargeted at the agent that owns the pause, as web's `resumeSelection`: a saved agent
         * other than the turn's runs as itself, any other owner rides as `agent_id` on the turn's fields.
         */
        fun ownedBy(resumeAgentId: String?): PinnedTurnConfig = when {
            resumeAgentId == null -> this
            !isEphemeralAgentId(resumeAgentId) && resumeAgentId != agentId -> copy(
                endpoint = EndpointConstants.AGENTS,
                endpointType = null,
                agentId = resumeAgentId,
                model = null,
                spec = null,
            )
            else -> copy(agentId = resumeAgentId)
        }
    }

    /**
     * Pins the config a turn is being sent with, at stream start.
     *
     * [spec] is the send spec that turn dispatched (null for edit / regenerate / continue, which
     * build their request from the current selection at this same moment, and for a stream this
     * client only reconnected to — there the live selection, restored from the conversation, is
     * the best available guess).
     *
     * [manualSkills] are the skill names a spec-less turn (regenerate / edit) replays: they can
     * turn the ephemeral skills flag on in the body, so the pin has to apply the same rule.
     *
     * Must run AFTER the session boundary that calls [clear], or the new turn's pin is wiped.
     */
    fun onTurnStarted(spec: QueuedMessage?, manualSkills: List<String>? = null) {
        pinnedTurn = spec?.toPinnedTurn() ?: captureTurnConfig(manualSkills)
        persistPin()
    }

    /**
     * Publishes the current pin under [conversationId] so a later ViewModel can resume against it.
     *
     * Called again when the id is minted: a brand-new chat has no conversation id at turn start,
     * and that is exactly the case that hands off to a different ViewModel before the first pause
     * arrives.
     */
    fun onConversationIdResolved(conversationId: String) {
        persistPin(conversationId)
    }

    /**
     * Records the run's generation epoch, echoed back as `generationCreatedAt` on the resume so
     * the server can fence it against a newer run reusing the same stream id (v0.8.8-rc1,
     * 409 RUN_REPLACED on mismatch). Sourced from the start POST's envelope
     * ([com.garfiec.librechat.core.model.StreamEvent.Created]) and from `GET /chat/status`'s
     * `createdAt` on the reconnect paths — the same two places web feeds its
     * `activeGenerationCreatedAtByConvoId` atom. Null (older server / SSE-only created frame)
     * sends the resume unfenced, which stays legal.
     *
     * Null means "this source carries no epoch", never "forget it": on every fresh send the
     * start POST's synthetic Created (epoch present) is followed by the server's own SSE
     * `created` frame (no epoch), and letting that second report null the field would send
     * every live-run resume unfenced. [clear]/[expireNow] are the resets.
     */
    fun onGenerationEpoch(createdAt: Long?) {
        if (createdAt != null) generationCreatedAt = createdAt
    }

    private fun persistPin(conversationId: String? = handle.state.conversationId) {
        val pin = pinnedTurn ?: return
        val id = conversationId ?: return
        resumePinStore.put(id, pin.toStored())
    }

    /** Records a newly-announced pause. Falls back to the live config if no turn pinned one. */
    fun onPendingAction(pendingAction: PendingAction) {
        if (pinnedTurn == null) {
            // Store before guess: a ViewModel that did not start this run has nothing useful in
            // its live selection, and capturing one here would shadow the pin the starting
            // ViewModel published.
            val conversationId = handle.state.conversationId
                ?: pendingAction.conversationId
                ?: pendingAction.streamId
            pinnedTurn = resumePinStore.get(conversationId)?.toPinnedTurn() ?: captureTurnConfig()
        }
        // The SAME pause is announced repeatedly: the ~120s SSE stall reconnects and its sync
        // frame replays it, and a foreground resume re-reads it off /chat/status. If a submit is
        // in flight for that action, clearing the resolving flag re-arms the controls under the
        // user, who submits again and gets a 409 for a decision that actually succeeded.
        val isSameActionMidSubmit = handle.state.isResolvingPendingAction &&
            inFlightActionId != null &&
            inFlightActionId == pendingAction.actionId
        // A re-announcement of the SAME pause must keep the drafts — the user may have been
        // typing into the panel through a reconnect. A different pause starts blank.
        val isSameAction = handle.state.pendingAction?.actionId == pendingAction.actionId
        // The same pause coming back after a session boundary cleared it (see [retainedPanel]).
        val restored = retainedPanel?.takeIf { !isSameAction && it.actionId == pendingAction.actionId }
        retainedPanel = null
        if (!isSameAction) cancelAutoAdvance()
        handle.update {
            this.pendingAction = pendingAction
            if (!isSameActionMidSubmit) isResolvingPendingAction = false
            if (!isSameAction) {
                pendingActionResumeFailed = false
                askAnswerDrafts = restored?.askDrafts.orEmpty()
                askActiveQuestionId = restored?.askActiveQuestionId
                askPanelCollapsed = restored?.askCollapsed ?: false
                toolDecisionDrafts = restored?.toolDrafts.orEmpty()
                toolActiveCallId = restored?.toolActiveCallId
                toolPanelCollapsed = restored?.toolCollapsed ?: false
            }
        }
        scheduleExpiry(pendingAction)
    }

    /**
     * Arms the expiry for a pause that carries [PendingAction.expiresAt] (v0.8.8: the server
     * treats the pause as stale past it and finalizes the run). When it passes, the card is
     * dismissed with the expiry copy instead of leaving controls up that can only 409 — the same
     * shape [clear] gives every other way a pause dies. Re-announcements re-arm idempotently; a
     * pause without the field never expires client-side, exactly as before.
     *
     * **The wait is measured server-side whenever it can be.** Both timestamps are the server's,
     * so `expiresAt - createdAt` is the TTL with the device clock subtracted out; comparing the
     * server's `expiresAt` against the device's own clock instead makes every HITL card on a
     * skewed device dismiss itself the moment it arrives, over a run that is genuinely paused and
     * would still accept the answer. Erring late is the safe direction: a resume posted past the
     * real expiry comes back 409 and is mapped to this same expiry copy. The cost is that a pause
     * first seen long after it was created (a stale status read) now waits out its TTL rather
     * than dismissing on sight — a card that 409s into the same copy on the first attempt.
     */
    private fun scheduleExpiry(pendingAction: PendingAction) {
        expiryJob?.cancel()
        expiryJob = null
        val expiresAt = pendingAction.expiresAt ?: return
        val actionId = pendingAction.actionId ?: return
        val wait = pendingAction.createdAt
            ?.let { createdAt -> expiresAt - createdAt }
            ?: (expiresAt - nowMillis())
        expiryJob = handle.scope.launch {
            if (wait > 0) delay(wait)
            expireNow(actionId, pauseExpiredMessage())
        }
    }

    /** Dismisses the pause as expired. Mirrors [clear]'s invalidation, plus the expiry copy. */
    private fun expireNow(actionId: String, message: String) {
        if (handle.state.pendingAction?.actionId != actionId) return
        // Also reached from the 409 mapping while the timer is still armed; cancelling from
        // inside the timer's own coroutine is safe (the remaining writes are non-suspending).
        expiryJob?.cancel()
        expiryJob = null
        cancelAutoAdvance()
        retainedPanel = null
        pinnedTurn = null
        generationCreatedAt = null
        // Invalidate any in-flight resume: its continuation then restores the typed answer
        // (unless the POST actually landed) instead of re-arming a card that no longer exists.
        epoch++
        inFlightActionId = null
        handle.update {
            pendingAction = null
            isResolvingPendingAction = false
            pendingActionResumeFailed = false
            askAnswerDrafts = emptyMap()
            askActiveQuestionId = null
            askPanelCollapsed = false
            resetToolPanel()
            error = message
        }
    }

    /**
     * Drops any pause without resolving it. Called at every stream end: whatever ended the run
     * (final frame, error, abort, expiry) has already made the pause unresolvable, and leaving
     * the card up would offer controls that can only 409. Also called at a reconnect into the
     * same run, which is why the panel's drafts are set aside in [retainedPanel] rather than lost.
     */
    fun clear() {
        expiryJob?.cancel()
        expiryJob = null
        cancelAutoAdvance()
        pinnedTurn = null
        generationCreatedAt = null
        epoch++
        inFlightActionId = null
        if (handle.state.pendingAction == null && !handle.state.isResolvingPendingAction) return
        handle.state.pendingAction?.actionId?.takeIf { it.isNotEmpty() }?.let { actionId ->
            val state = handle.state
            retainedPanel = RetainedPanel(
                actionId = actionId,
                askDrafts = state.askAnswerDrafts,
                askActiveQuestionId = state.askActiveQuestionId,
                askCollapsed = state.askPanelCollapsed,
                toolDrafts = state.toolDecisionDrafts,
                toolActiveCallId = state.toolActiveCallId,
                toolCollapsed = state.toolPanelCollapsed,
            )
        }
        handle.update {
            pendingAction = null
            isResolvingPendingAction = false
            pendingActionResumeFailed = false
            askAnswerDrafts = emptyMap()
            askActiveQuestionId = null
            askPanelCollapsed = false
            resetToolPanel()
        }
    }

    /** Resolves a `tool_approval` pause with one decision per paused tool call. */
    fun submitToolDecisions(decisions: List<ToolApprovalResolution>) {
        submit(answerText = null) { request -> request.copy(decisions = decisions) }
    }

    /**
     * Resolves a single-question `ask_user_question` pause from the docked panel.
     *
     * Nothing is re-homed on a failure that keeps the card, for the same reason as [submitAnswers]:
     * the panel's words live in `askAnswerDrafts` under the action id, still on screen, while the
     * composer is hidden behind the panel — restoring into it would resurface an answer that already
     * went up (or Skip's declined sentinel) the moment the pause resolves. The composer's own send
     * goes through [submitAnswerFromComposer], which does restore.
     */
    fun submitAnswer(answer: String) {
        submit(answerText = null) { request -> request.copy(answer = answer) }
    }

    /**
     * The composer's send on a single-question pause. Folds in whatever the user already picked
     * or typed in the docked panel (drafted under the action id), so choosing an option there and
     * then typing a qualifier in the composer sends both rather than silently dropping the pick.
     * A failed submit hands back only the composer's own [text]; the panel keeps its draft.
     */
    fun submitAnswerFromComposer(text: String) {
        val state = handle.state
        val action = state.pendingAction
        val draft = action?.actionId?.let { state.askAnswerDrafts[it] } ?: AskAnswerDraft()
        val typed = listOf(draft.freeText.trim(), text.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        val answer = composeAskAnswer(action?.payload?.question?.options.orEmpty(), draft.selectedOptions, typed)
        submit(answerText = text) { request -> request.copy(answer = answer) }
    }

    /**
     * Resolves a batched `ask_user_question` pause — one answer per question id.
     *
     * The route branches on the PAYLOAD, not on the body: a pause carrying `questions` rejects a
     * bare `answer` and requires this map to cover every id exactly. So the caller must key it
     * from the payload's own ids; anything the payload does not name is 400 "Answers contain an
     * unknown question id", and anything it names but this omits is 400 "Answers are required for
     * every question".
     *
     * Nothing is re-homed on a failure that keeps the card. A batch's words live in
     * `askAnswerDrafts`, which the card renders and which a failed submit keeps, so handing them to
     * the composer would duplicate text the user can still see — and would arm a composer send that `answerNextBatchQuestion`
     * can only refuse (every question already answered), which is a send that silently does
     * nothing. Retry stays on the card, which is what the failure branch keeps up.
     */
    fun submitAnswers(answers: Map<String, String>) {
        if (answers.isEmpty()) return
        submit(answerText = null) { request ->
            request.copy(answers = answers)
        }
    }

    /** The card's own per-question editor, writing the draft the whole batch is submitted from. */
    fun updateAskAnswerDraft(questionId: String, draft: AskAnswerDraft) {
        if (questionId.isEmpty()) return
        if (handle.state.askAnswerDrafts[questionId] == draft) return
        handle.update { askAnswerDrafts = askAnswerDrafts + (questionId to draft) }
    }

    fun selectAskQuestion(questionId: String) {
        if (handle.state.askActiveQuestionId == questionId) return
        cancelAutoAdvance()
        handle.update { askActiveQuestionId = questionId }
    }

    fun setAskPanelCollapsed(collapsed: Boolean) {
        if (handle.state.askPanelCollapsed == collapsed) return
        handle.update { askPanelCollapsed = collapsed }
    }

    /** The tool-approval panel's per-call editor, writing the draft the batch is submitted from. */
    fun updateToolDecisionDraft(toolCallId: String, draft: ToolDecisionDraft) {
        if (toolCallId.isEmpty()) return
        if (handle.state.toolDecisionDrafts[toolCallId] == draft) return
        handle.update { toolDecisionDrafts = toolDecisionDrafts + (toolCallId to draft) }
    }

    fun selectToolCall(toolCallId: String) {
        if (handle.state.toolActiveCallId == toolCallId) return
        cancelAutoAdvance()
        handle.update { toolActiveCallId = toolCallId }
    }

    fun setToolPanelCollapsed(collapsed: Boolean) {
        if (handle.state.toolPanelCollapsed == collapsed) return
        handle.update { toolPanelCollapsed = collapsed }
    }

    /**
     * An option row's tap on the ask panel: records [draft], the selection after the tap.
     *
     * A single-select pick is a complete answer: after a beat (so the pick is seen landing) the
     * panel moves on as [advance] says. Re-picking an already answered question never moves on by
     * itself; the user may still be reviewing.
     */
    fun pickAskOption(questionId: String, draft: AskAnswerDraft, advance: PausePanelAutoAdvance) {
        val question = handle.state.pendingAction?.toAskPanelModel()?.questions?.firstOrNull { it.id == questionId }
        val wasAnswered = question != null &&
            composeAskAnswer(question.options, handle.state.askAnswerDrafts[questionId] ?: AskAnswerDraft()).isNotBlank()
        cancelAutoAdvance()
        updateAskAnswerDraft(questionId, draft)
        // An empty selection after the tap is a deselect.
        if (question == null || question.multiSelect || draft.selectedOptions.isEmpty() || wasAnswered) return
        val picked = composeAskAnswer(question.options, draft)
        autoAdvance.schedule {
            val model = handle.state.pendingAction?.toAskPanelModel() ?: return@schedule
            val ids = model.questions.map { it.id }
            val drafts = handle.state.askAnswerDrafts
            val answers = model.questions.associate { it.id to composeAskAnswer(it.options, drafts[it.id] ?: AskAnswerDraft()) }
            val activeIndex = pausePanelActiveIndex(ids, handle.state.askActiveQuestionId)
            // Decided on what is recorded NOW, not at the tap: a re-pick, a deselect or a typed
            // qualifier inside the beat means the user is still editing, and the tap-time answers
            // would submit the pick they just replaced.
            if (ids[activeIndex] != questionId || answers[questionId] != picked) return@schedule
            moveOn(
                advance = advance,
                ids = ids,
                activeIndex = activeIndex,
                nextOpen = { nextBlankQuestionIndex(ids, answers, activeIndex) },
                select = ::selectAskQuestion,
                submit = {
                    if (model.isBatch) submitAnswers(answers) else submitAnswer(answers.getValue(ids.first()))
                },
            )
        }
    }

    /**
     * A decision tapped on the tool-approval panel: records [draft], the call's draft after the tap.
     *
     * Approve is a complete decision: after a beat (so the pick is seen landing) the panel moves on
     * as [advance] says. Edit, Respond and Reject reveal a field instead and never move on (Reject's
     * is the optional reason, which web offers too), and a call that was already decided never
     * moves on by itself; the user is reviewing.
     */
    fun pickToolDecision(toolCallId: String, draft: ToolDecisionDraft, advance: PausePanelAutoAdvance) {
        val wasComplete = handle.state.toolDecisionDrafts[toolCallId]?.toResolution(toolCallId) != null
        cancelAutoAdvance()
        updateToolDecisionDraft(toolCallId, draft)
        val decision = draft.decision
        if (decision != ToolApprovalDecisions.APPROVE || wasComplete) return
        autoAdvance.schedule {
            val payload = handle.state.pendingAction?.takeIf { it.isToolApproval }?.payload
                ?: return@schedule
            val ids = payload.actionRequests.map { it.toolCallId }
            if (ids.isEmpty()) return@schedule
            val drafts = handle.state.toolDecisionDrafts
            val activeIndex = pausePanelActiveIndex(ids, handle.state.toolActiveCallId)
            // Decided on what is recorded NOW, not at the tap: a different pick inside the beat
            // means the user is still deciding.
            if (ids[activeIndex] != toolCallId || drafts[toolCallId]?.decision != decision) return@schedule
            moveOn(
                advance = advance,
                ids = ids,
                activeIndex = activeIndex,
                nextOpen = { nextUndecidedCallIndex(ids, drafts, activeIndex) },
                select = ::selectToolCall,
                submit = { toolBatchResolutions(payload, drafts)?.let(::submitToolDecisions) },
            )
        }
    }

    /**
     * Drops a scheduled move. Besides the delegate's own cancel points, the panel calls this when
     * the layout a pick was made in leaves the screen (a fold or rotation inside the beat), so a
     * compact pick cannot submit under the wide layout, which never does.
     */
    fun cancelAutoAdvance() = autoAdvance.cancel()

    private fun PendingActionWrites.resetToolPanel() {
        toolDecisionDrafts = emptyMap()
        toolActiveCallId = null
        toolPanelCollapsed = false
    }

    /**
     * The composer's send during a batched pause: fills the question on the panel's active tab
     * (or, if that one is already answered, the first question that has no answer yet), moves
     * the panel to the next blank question, and submits the whole batch through [submitAnswers]
     * once every question has one.
     *
     * There is deliberately no per-question resume: the route requires the answers map to cover
     * every id and 400s a partial submission, so a batch can only ever go up whole. Until it
     * does, the words live in the same `askAnswerDrafts` the CARD reads and writes — that is the
     * point of hoisting them, and a store the card cannot see leaves its field empty and its Send
     * disabled over an answer already recorded.
     *
     * Returns false when it could take nothing — a blank send, a resolve already in flight, a
     * pause that is not an answerable batch, or a batch that is already fully answered (the card
     * owns the submit from there). The caller keeps the composer's text in that case.
     */
    fun answerNextBatchQuestion(text: String): Boolean {
        val state = handle.state
        if (state.isResolvingPendingAction) return false
        val action = state.pendingAction ?: return false
        if (action.actionId == null) return false
        val questions = action.payload?.questions ?: return false
        if (questions.isEmpty() || questions.any { !it.isAnswerable }) return false
        val drafts = state.askAnswerDrafts
        val answers = questions.associate { question ->
            question.id to composeAskAnswer(question.options, drafts[question.id] ?: AskAnswerDraft())
        }
        // The tab on screen if it still needs an answer — that is the question the user is
        // reading — else the first one that does.
        val active = questions.firstOrNull { it.id == state.askActiveQuestionId }
            ?.takeIf { answers.getValue(it.id).isBlank() }
        val target = active ?: questions.firstOrNull { answers.getValue(it.id).isBlank() } ?: return false
        val typed = text.trim().take(askFreeTextBudget(target.options, emptyList()))
        if (typed.isEmpty()) return false
        // Recomputed from what is being written rather than read back off the panel, whose own
        // report of the composed answer rides an effect that has not run yet.
        val filled = answers + (target.id to composeAskAnswer(target.options, emptyList(), typed))
        // Move the panel on to the next question still blank — the same forward-and-wrap walk as
        // the panel's own advance, so consecutive sends walk the tabs in order — or, once none is
        // left, submit the batch.
        val next = nextBlankQuestionIndex(questions.map { it.id }, filled, questions.indexOf(target))
        handle.update {
            askAnswerDrafts = askAnswerDrafts + (target.id to AskAnswerDraft(freeText = typed))
            if (next != null) askActiveQuestionId = questions[next].id
        }
        if (next == null) submitAnswers(filled)
        return true
    }

    /**
     * Posts the decision and clears the pause on success.
     *
     * The pause is cleared only after the server accepts it. Clearing optimistically would, on a
     * 409 (someone else resolved it, or it expired), leave the run with no controls and no way
     * back to them — the card is the only route to a resume.
     *
     * [answerText] is the composer's prose for a SINGLE-question `ask_user_question` pause
     * ([submitAnswerFromComposer]) — text that exists nowhere else once the composer is cleared.
     * Null for tool decisions and for every panel-origin submit, single or batch, whose words stay
     * in `askAnswerDrafts`, on the panel.
     * It is captured by the continuation rather than stored in a field precisely because [clear]
     * can run while this is in flight: the closure survives that, a field would have to be
     * cleaned up by the very code path that invalidates the pause.
     */
    private fun submit(
        answerText: String?,
        withDecision: (ChatResumeRequest) -> ChatResumeRequest,
    ) {
        cancelAutoAdvance()
        val state = handle.state
        val action = state.pendingAction ?: return
        val actionId = action.actionId ?: return
        val conversationId = state.conversationId ?: action.conversationId ?: action.streamId ?: return
        if (state.isResolvingPendingAction) return
        // Order matters: this ViewModel's own pin, then one published by the ViewModel that
        // actually started the run, and only then a guess from the live selection. The guess
        // cannot reproduce ephemeralAgent or promptPrefix, so it 403s on any run started with a
        // tool, an MCP server or custom instructions.
        val pinned = pinnedTurn ?: resumePinStore.get(conversationId)?.toPinnedTurn()
        // No pin anywhere means the run was started by a process that is gone (ResumePinStore is
        // deliberately in-memory), so the fingerprint below is a GUESS off the live selection. It
        // matches for a plain run and cannot match one started with tools, an MCP server or custom
        // instructions — the server 403s those. Logged so a 403 in the field is attributable.
        if (pinned == null) Logger.d { "Resuming with a guessed fingerprint; no pin for $conversationId" }
        val turn = (pinned ?: captureTurnConfig()).ownedBy(action.resumeAgentId)

        handle.update { isResolvingPendingAction = true }
        inFlightActionId = actionId
        val issuedEpoch = epoch
        handle.scope.launch {
            val request = withDecision(
                ChatResumeRequest(
                    conversationId = conversationId,
                    actionId = actionId,
                    generationCreatedAt = generationCreatedAt,
                    endpoint = turn.endpoint,
                    endpointType = turn.endpointType,
                    agentId = turn.agentId,
                    model = turn.model,
                    spec = turn.spec,
                    promptPrefix = turn.promptPrefix,
                    ephemeralAgent = turn.ephemeralAgent,
                    isTemporary = turn.isTemporary.takeIf { it },
                ),
            )
            val result = chatRepository.resumeChat(request)
            // The pause this POST resolves is gone and something else owns the state now — a
            // newer run may have announced its own pause. Writing here would wipe it.
            if (issuedEpoch != epoch) {
                Logger.d { "Resume answered after its pause was cleared; dropping the result" }
                // The shared pause fields are off limits, but the words are not the pause. Give
                // them back UNLESS the POST actually landed, in which case the run already has
                // them and restoring would invite the user to send the same thing twice.
                if (result !is Result.Success) answerText?.let(restoreAnswer)
                return@launch
            }
            inFlightActionId = null
            when (result) {
                is Result.Success -> {
                    retainedPanel = null
                    pinnedTurn = null
                    resumePinStore.remove(conversationId)
                    val rejected = request.decisions.orEmpty().filter { it.decision == ToolApprovalDecisions.REJECT }
                    handle.update {
                        rejectedCallIds = rejected.mapTo(HashSet()) { it.toolCallId }
                        pendingAction = null
                        isResolvingPendingAction = false
                        pendingActionResumeFailed = false
                        askAnswerDrafts = emptyMap()
                        askActiveQuestionId = null
                        askPanelCollapsed = false
                        resetToolPanel()
                    }
                }
                is Result.Error -> {
                    Logger.w(result.exception) { "Failed to resume paused run: ${result.message}" }
                    val dismissal = action.dismissalAfterFailure(result.exception as? ApiException, nowMillis())
                    if (dismissal != null) {
                        // The panel goes with the pause, so the words typed into it go back to the
                        // composer too, ahead of the composer's own.
                        val typed = handle.state.askAnswerDrafts.values.map { it.freeText } + listOfNotNull(answerText)
                        typed.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { null }?.let(restoreAnswer)
                        val message = when (dismissal) {
                            ResumeDismissal.PROJECT_CONTEXT_CHANGED -> StreamErrorType.PROJECT_CONTEXT_CHANGED.marker
                            ResumeDismissal.EXPIRED -> pauseExpiredMessage()
                            ResumeDismissal.GONE -> pauseGoneMessage()
                        }
                        expireNow(actionId, message)
                        return@launch
                    }
                    // The card stays up so a transient failure can be retried. A composer-origin
                    // submit emptied the composer to send, so its text comes back; a panel submit
                    // passes null because its drafts are still on the panel (see [submitAnswers]).
                    answerText?.let(restoreAnswer)
                    val notice = resumeFailureNotice(result, fingerprintRejectedMessage, resumeFailureMessage)
                    handle.update {
                        isResolvingPendingAction = false
                        pendingActionResumeFailed = true
                        error = notice
                    }
                }
                is Result.Loading -> {
                    answerText?.let(restoreAnswer)
                    handle.update { isResolvingPendingAction = false }
                }
            }
        }
    }

    private fun QueuedMessage.toPinnedTurn() = PinnedTurnConfig(
        endpoint = endpoint,
        endpointType = dispatch.endpointType,
        agentId = agentId.takeIf { endpoint == EndpointConstants.AGENTS },
        model = model,
        spec = modelSpec,
        promptPrefix = modelParamsPayload.promptPrefix(),
        // What the body carried: picked skills turn the ephemeral flag on there.
        ephemeralAgent = ephemeralAgent.withManualSkillsFlag(endpoint, manualSkills),
        isTemporary = isTemporary,
    )

    private fun PinnedTurnConfig.toStored() = ResumeTurnPin(
        endpoint = endpoint,
        endpointType = endpointType,
        agentId = agentId,
        model = model,
        spec = spec,
        promptPrefix = promptPrefix,
        ephemeralAgent = ephemeralAgent,
        isTemporary = isTemporary,
    )

    private fun ResumeTurnPin.toPinnedTurn() = PinnedTurnConfig(
        endpoint = endpoint,
        endpointType = endpointType,
        agentId = agentId,
        model = model,
        spec = spec,
        promptPrefix = promptPrefix,
        ephemeralAgent = ephemeralAgent,
        isTemporary = isTemporary,
    )

    private fun captureTurnConfig(manualSkills: List<String>? = null): PinnedTurnConfig {
        val state = handle.state
        val dispatch = requestBuilder.currentDispatch()
        val isAgent = state.selectedEndpoint == EndpointConstants.AGENTS
        return PinnedTurnConfig(
            endpoint = state.selectedEndpoint,
            endpointType = dispatch.endpointType,
            agentId = if (isAgent) state.selectedModel else null,
            model = state.selectedModel,
            spec = state.selectedSpec,
            promptPrefix = requestBuilder.buildModelParams().promptPrefix(),
            ephemeralAgent = requestBuilder.buildEphemeralAgent().withManualSkillsFlag(state.selectedEndpoint, manualSkills),
            isTemporary = state.isTemporaryChat,
        )
    }

    /** Reads the fingerprinted `promptPrefix` back out of a model-parameter payload. */
    private fun JsonObject?.promptPrefix(): String? =
        (this?.get(PROMPT_PREFIX_KEY) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        const val PROMPT_PREFIX_KEY = "promptPrefix"
    }
}

private enum class ResumeDismissal { PROJECT_CONTEXT_CHANGED, EXPIRED, GONE }

/**
 * Why a failed resume dismisses this pause, or null when the card stays for a retry. A 409 coded
 * `PROJECT_CONTEXT_CHANGED`, at any time: the server finalized the run because the chat's project
 * changed during the pause. Any other 409 past the pause's own expiry is the expiry: the server has
 * finalized the run (clock skew can land this before the local timer), so retrying can only 409.
 * A 404: the server holds no paused generation for this chat (gone, or not a chat run).
 */
private fun PendingAction.dismissalAfterFailure(exception: ApiException?, now: Long): ResumeDismissal? {
    val statusCode = exception?.statusCode
    return when {
        statusCode == HTTP_CONFLICT &&
            ServerErrorCode.generationCodeOf(exception?.body) == ServerErrorCode.PROJECT_CONTEXT_CHANGED ->
            ResumeDismissal.PROJECT_CONTEXT_CHANGED
        statusCode == HTTP_CONFLICT && expiresAt?.let { now >= it } == true -> ResumeDismissal.EXPIRED
        statusCode == HTTP_NOT_FOUND -> ResumeDismissal.GONE
        else -> null
    }
}

private const val HTTP_CONFLICT = 409
private const val HTTP_NOT_FOUND = 404

/** The resume route's answer to a request fingerprint that does not match the paused run. */
private const val HTTP_FORBIDDEN = 403
private const val HTTP_SERVICE_UNAVAILABLE = 503
private const val HTTP_TOO_MANY_REQUESTS = 429

/** What a failed resume that keeps the card says. */
private fun resumeFailureNotice(
    result: Result.Error,
    fingerprintRejectedMessage: () -> String,
    resumeFailureMessage: (String?) -> String,
): String {
    val exception = result.exception as? ApiException
    val statusCode = exception?.statusCode
    // Two 403 families: a decision the policy no longer permits names the calls in
    // `disallowed` and can be fixed by choosing again; anything else is the fingerprint (or
    // ownership) check, which no answer from here can pass.
    val decisionNotPermitted = statusCode == HTTP_FORBIDDEN && isDisallowedDecisionBody(exception?.body)
    val code = exception?.let { ServerErrorCode.from(it.body) ?: it.message }
    // The resume route runs the message limiters and moderation over the answer. Their refusal
    // names what to do next (wait, or edit): a 200 with SSE frames on older servers, a 429/403
    // `{ message }` on newer ones. Neither is the fingerprint check.
    return refusalErrorMarker(result.exception) ?: when {
        decisionNotPermitted -> ChatNotice.TOOL_DECISION_NOT_PERMITTED.marker()
        statusCode == HTTP_SERVICE_UNAVAILABLE && code == ServerErrorCode.RESUME_CONTEXT_UNAVAILABLE ->
            ChatNotice.RESUME_CONTEXT_UNAVAILABLE.marker()
        statusCode == HTTP_TOO_MANY_REQUESTS && code == StreamErrorType.TOKEN_BALANCE.wire ->
            StreamErrorType.TOKEN_BALANCE.marker
        isResumeDenial(result.exception) -> resumeDenialMarker(result.exception) ?: resumeFailureMessage(result.message)
        statusCode == HTTP_FORBIDDEN -> fingerprintRejectedMessage()
        else -> resumeFailureMessage(result.message)
    }
}

/** Where a complete pick takes the panel from [activeIndex], once its beat has passed. */
private inline fun moveOn(
    advance: PausePanelAutoAdvance,
    ids: List<String>,
    activeIndex: Int,
    nextOpen: () -> Int?,
    select: (String) -> Unit,
    submit: () -> Unit,
) {
    when (advance) {
        PausePanelAutoAdvance.AdvanceOrSubmit -> {
            val next = nextOpen()
            if (next == null) submit() else select(ids[next])
        }
        PausePanelAutoAdvance.NextTab -> if (activeIndex < ids.lastIndex) select(ids[activeIndex + 1])
    }
}

/** One scheduled auto-advance at a time: scheduling replaces it, and it never runs while a resolve is in flight. */
private class AutoAdvanceSlot(private val scope: CoroutineScope, private val isResolving: () -> Boolean) {
    private var job: Job? = null

    fun schedule(proceed: () -> Unit) {
        cancel()
        job = scope.launch {
            delay(PAUSE_PANEL_AUTO_ADVANCE_DELAY_MS)
            if (!isResolving()) proceed()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}

/** The resume route's "Decision not permitted" 403 carries the offending calls in `disallowed`. */
internal fun isDisallowedDecisionBody(body: String?): Boolean {
    if (body.isNullOrBlank()) return false
    val obj = try {
        Json.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return false
    return obj["disallowed"] is JsonArray
}
