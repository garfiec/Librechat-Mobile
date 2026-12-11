package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.FileReference
import com.garfiec.librechat.core.model.PendingSteer
import com.garfiec.librechat.core.model.ReasoningOverride
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.TitleStreamEvent
import com.garfiec.librechat.core.model.code.CodeWorkspaceSubmission
import com.garfiec.librechat.core.model.request.AddedConversation
import com.garfiec.librechat.core.model.request.ChatResumeRequest
import com.garfiec.librechat.core.model.request.EditedContent
import com.garfiec.librechat.core.model.request.EphemeralAgent
import com.garfiec.librechat.core.model.request.SteerArmRequest
import com.garfiec.librechat.core.model.request.SteerCancelRequest
import com.garfiec.librechat.core.model.request.SteerRequest
import com.garfiec.librechat.core.model.response.ChatAbortResponse
import com.garfiec.librechat.core.model.response.ChatResumeResponse
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.core.model.response.SteerArmResponse
import com.garfiec.librechat.core.model.response.SteerCancelResponse
import com.garfiec.librechat.core.model.response.SteerResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

interface ChatRepository {
    fun startChat(
        text: String,
        conversationId: String?,
        endpoint: String,
        endpointType: String? = null,
        key: String? = null,
        modelDisplayLabel: String? = null,
        model: String?,
        userMessageId: String? = null,
        parentMessageId: String? = null,
        agentId: String? = null,
        overrideParentMessageId: String? = null,
        responseMessageId: String? = null,
        isEdited: Boolean = false,
        isRegenerate: Boolean = false,
        compact: Boolean? = null,
        isContinued: Boolean = false,
        webSearch: Boolean = false,
        files: List<FileReference>? = null,
        addedConvo: AddedConversation? = null,
        ephemeralAgent: EphemeralAgent? = null,
        isTemporary: Boolean = false,
        modelParams: JsonObject? = null,
        /** Quoted excerpts riding this turn (v0.8.7); null/empty sends none. */
        quotes: List<String>? = null,
        spec: String? = null,
        /** Project to file a NEW conversation into; pass it on the first turn only. */
        chatProjectId: String? = null,
        /** Skill names picked for this turn; see `ChatRequest.manualSkills`. */
        manualSkills: List<String>? = null,
        /**
         * An edited assistant content part the new reply continues from. Must be paired with
         * [responseMessageId] = the edited message's id; see `EditedContent`.
         */
        editedContent: EditedContent? = null,
        /** Reasoning for this turn only; see `ChatRequest.reasoningOverride`. */
        reasoningOverride: ReasoningOverride? = null,
        /**
         * The chat's code-workspace decision for this turn; null or [CodeWorkspaceSubmission.NONE]
         * sends neither field. Agents endpoint only.
         */
        codeWorkspace: CodeWorkspaceSubmission? = null,
    ): Flow<StreamEvent>

    /**
     * Asks the server to stop the in-flight turn. The response is only an ack — the stopped
     * turn arrives as an `aborted` final frame on the SSE stream, which must stay open.
     *
     * [streamId] may be null (Stop before the `created` milestone assigns a conversation id):
     * when no id resolves, the abort route falls back to the caller's most recent active job.
     *
     * [isTemporary] is forwarded so the server stamps the partial it persists with the temp-chat
     * expiry; omitting it leaves the row with no TTL. See [ChatAbortRequest].
     *
     * [generationCreatedAt] is the run's epoch: on a mismatch the server aborts nothing and answers
     * 409 `RUN_REPLACED`, returned here as an error.
     *
     * The ack carries `pendingSteers` — steers the aborted run never injected, handed over
     * claim-on-read. [claimSteers] receives them before this returns and the returned response
     * has the list emptied, so the hand-over cannot be skipped by a caller that only reads
     * `success`. See [checkStreamStatus] for why the claim is a parameter rather than a flow.
     */
    suspend fun abortChat(
        streamId: String?,
        isTemporary: Boolean = false,
        generationCreatedAt: Long? = null,
        claimSteers: (List<PendingSteer>) -> Unit,
    ): Result<ChatAbortResponse>

    /**
     * Resolves a run paused for human review (tool approval / ask-user question).
     *
     * Ack-only, like [abortChat]: the resumed turn continues over the SSE stream the caller is
     * already collecting, so nothing here opens or re-opens a stream. The request must replay the
     * paused turn's agent selection — see [ChatResumeRequest].
     */
    suspend fun resumeChat(request: ChatResumeRequest): Result<ChatResumeResponse>

    /**
     * Queues instruction text for injection into the run currently generating on this
     * conversation (v0.8.8 mid-run steering). Ack-only: acceptance means queued, and the
     * injection itself arrives as `on_steer_applied` on the open SSE stream.
     *
     * A rejection is expected traffic, not an exception path — the run may have just ended,
     * paused, or filled its queue. Every rejection degrades the same way: the text goes to the
     * follow-up queue, whose drain fires it as soon as the run is over. No outcome may drop
     * the user's text.
     */
    suspend fun steerChat(request: SteerRequest): Result<SteerResponse>

    /** Queues a compaction into the live run at [generationCreatedAt] (0.8.10-rc1). */
    suspend fun queueCompaction(conversationId: String, generationCreatedAt: Long): Result<Unit>

    /**
     * Withdraws a queued steer before it is injected. Succeeding with `removed = false` means
     * the cancel lost its race, which is not an error — the steer is already in the reply.
     */
    suspend fun cancelSteer(request: SteerCancelRequest): Result<SteerCancelResponse>

    /**
     * Upgrades a queued steer to an interrupt in place. `armed = false` is a success: the steer
     * already went in, was cancelled, the run ended, or (`PREEMPT_UNSUPPORTED`) it can't be
     * interrupted. The words are never at stake — the steer stays queued either way.
     */
    suspend fun armSteer(request: SteerArmRequest): Result<SteerArmResponse>

    /**
     * Reads the server's view of the run on [conversationId].
     *
     * The response carries `unrecoveredSteers` **claim-on-read**: the server deletes its copy as
     * it answers, so a caller that reads only `active` destroys the user's queued text. That is
     * why claiming is a required parameter rather than something the caller does afterwards —
     * [claimSteers] is invoked inside this call, before it returns, so no guard or early `return`
     * at the call site can come between the read and the claim. The returned response has
     * `unrecoveredSteers` emptied; there is nothing left to forget.
     *
     * Deliberately a per-call lambda rather than a repository-level flow: this repository is a
     * singleton, so a broadcast would deliver one conversation's steers to every live
     * `ChatViewModel` (the landing and chat view models coexist during a new-chat handoff).
     */
    suspend fun checkStreamStatus(
        conversationId: String,
        claimSteers: (List<PendingSteer>) -> Unit,
    ): ChatStatusResponse

    fun resumeStream(conversationId: String): Flow<StreamEvent>

    /**
     * Follows a new conversation's pending title (0.8.10-rc1), ending with [TitleStreamEvent.Ended].
     * `Ended(settled = false)` means nothing told the title: ask `/gen_title`.
     */
    fun followTitle(conversationId: String): Flow<TitleStreamEvent>

    /** Conversations with a live generation job for the signed-in user (running or paused for review). */
    suspend fun getActiveJobIds(): Result<Set<String>>
}
