package com.garfiec.librechat.core.model.response

import kotlinx.serialization.Serializable

/**
 * The phase-1 envelope of the two-phase SSE protocol: `POST /api/agents/chat/{endpoint}`.
 *
 * [conversationId] is the stream id, and phase 2 is a GET against it. [parentMessageId] says the
 * server re-parented the turn. The rest is decode surface.
 *
 * **This client speaks generation protocol v1** and advertises nothing, so the server keeps it
 * there. Every v2-only behaviour (structured reconcile frames, `on_steer_updated`, steer
 * replacement fencing) is unreachable until the client opts in on all three transports — body,
 * query and the `x-librechat-generation-protocol` header, where the LOWER of the markers wins.
 * Opting in is deliberately out of scope here.
 */
@Serializable
data class ChatStartResponse(
    val conversationId: String,
    /**
     * `started` on an ordinary send. A newer server can also answer `resumed`, `replaced`,
     * `settled` or `predecessor_mismatch`. Notably `settled` carries **no `streamId`** — the run
     * this request would have started has already finished, so there is nothing to subscribe to.
     */
    val status: String? = null,
    /**
     * The generation epoch, used server-side to fence a stale abort/resume/steer against a newer
     * turn that reused the same conversation-scoped stream id. Omitting it from later requests
     * stays legal but leaves them unfenced.
     */
    val generationCreatedAt: Long? = null,
    /** The protocol the server settled on for this generation. 1 for this client. */
    val generationProtocolVersion: Int? = null,
    /**
     * Present only when the server moved the user turn under a different parent than the one sent
     * (0.8.10-rc1): background completions added turns after the branch tip this client knew.
     */
    val parentMessageId: String? = null,
    /** The reply's id, named alongside a moved parent and on a resumed start. */
    val responseMessageId: String? = null,
)
