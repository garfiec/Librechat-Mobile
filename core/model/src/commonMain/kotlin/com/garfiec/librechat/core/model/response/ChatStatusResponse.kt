package com.garfiec.librechat.core.model.response

import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.PendingSteer
import kotlinx.serialization.Serializable

@Serializable
data class ChatStatusResponse(
    /**
     * True while the server considers the run resumable. Note this is **not** the same as
     * "tokens are still arriving": a run paused for human review (`status == "requires_action"`
     * with a live [pendingAction]) also reports active, so the client resumes/subscribes
     * rather than treating the turn as finished.
     */
    val active: Boolean = false,
    val conversationId: String? = null,
    /** Job status — `"running"` | `"requires_action"` | terminal states. Absent when no job exists. */
    val status: String? = null,
    /**
     * The live job's generation epoch (its creation timestamp). Echoed back as
     * `generationCreatedAt` on `POST /chat/resume` so the server can fence the resume against a
     * newer run that reused the same stream id (409 RUN_REPLACED on mismatch).
     */
    val createdAt: Long? = null,
    /**
     * The live human-review prompt when the run is paused, as a client-safe projection.
     * Null when the run is streaming normally, when no job exists, or when the pause has
     * gone stale.
     */
    val pendingAction: PendingAction? = null,
    /**
     * Acknowledged steers the terminal parked because no subscriber was live to receive them.
     * Claim-on-read: the server clears them once returned, so a caller that ignores this list
     * drops them permanently. Only populated when the run is *not* active.
     *
     * **Always empty on a value returned by `ChatRepository.checkStreamStatus`** — that call
     * hands the list to its `claimSteers` parameter and empties it here, so the claim cannot be
     * skipped. This field carries data only on the raw wire decode.
     */
    val unrecoveredSteers: List<PendingSteer> = emptyList(),
    /**
     * The run's temporary state as the server recorded it at admission (v0.8.9-rc1), so a client
     * attaching to it after a reload keeps a temporary chat out of its cache and titling.
     */
    val isTemporary: Boolean = false,
    val resumeState: StatusResumeState? = null,
    /** How the conversation's last run ended (0.8.10-rc1), once its end is persisted; null while live. */
    val terminalOutcome: TerminalOutcome? = null,
    /** The approval mode the live run decides its gated code calls under; absent once it ended. */
    val codeApprovalMode: String? = null,
)

/** A finished run's identity and disposition, as `/chat/status` reports it for an inactive run. */
@Serializable
data class TerminalOutcome(
    /** The run's generation epoch: proof that a run started at this time. */
    val createdAt: Long? = null,
    /** [STATUS_COMPLETE] | [STATUS_ABORTED] | [STATUS_ERROR]. */
    val status: String? = null,
    val userMessageId: String? = null,
    val responseMessageId: String? = null,
    val clientRequestId: String? = null,
) {
    companion object {
        const val STATUS_COMPLETE = "complete"
        const val STATUS_ABORTED = "aborted"
        const val STATUS_ERROR = "error"
    }
}

@Serializable
data class StatusResumeState(
    /** The run's request message, which its reply is saved under. */
    val userMessage: StatusResumeUserMessage? = null,
    val responseMessageId: String? = null,
)

@Serializable
data class StatusResumeUserMessage(
    val messageId: String? = null,
    val conversationId: String? = null,
    val parentMessageId: String? = null,
    val text: String? = null,
    val privacyRevision: String? = null,
)
