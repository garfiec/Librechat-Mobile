package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.model.request.ChatAbortRequest
import com.garfiec.librechat.core.model.request.ChatResumeRequest
import com.garfiec.librechat.core.model.request.QueueCompactionRequest
import com.garfiec.librechat.core.model.request.SteerArmRequest
import com.garfiec.librechat.core.model.request.SteerCancelRequest
import com.garfiec.librechat.core.model.request.SteerRequest
import com.garfiec.librechat.core.model.response.ActiveJobsResponse
import com.garfiec.librechat.core.model.response.ChatAbortResponse
import com.garfiec.librechat.core.model.response.ChatResumeResponse
import com.garfiec.librechat.core.model.response.ChatStartResponse
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.core.model.response.SteerArmResponse
import com.garfiec.librechat.core.model.response.SteerCancelResponse
import com.garfiec.librechat.core.model.response.SteerResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.path
import kotlinx.serialization.json.JsonObject

class ChatApi constructor(
    private val client: HttpClient,
) {
    /**
     * POST /api/agents/chat/{endpoint} — phase-1 of the two-phase SSE protocol.
     *
     * A 200 that is not JSON is usually the server's middleware refusing the send (rate limit,
     * ban, moderation, someone else's conversation), thrown as [ChatRefusal] describes. Anything
     * else non-JSON is a body this client cannot read: v0.8.5-rc1 with `summarization: enabled:
     * true` was observed answering 200 with no `Content-Type` and no refusal, which makes Ktor's
     * content-negotiation throw `NoTransformationFoundException` — a Ktor-internal stack trace on
     * screen. That case is translated to an [ApiException] naming a version mismatch.
     */
    @Throws(Exception::class)
    suspend fun startChat(endpoint: String, body: JsonObject): ChatStartResponse {
        val response = client.post {
            url { path("api/agents/chat/$endpoint") }
            setBody(body)
        }
        if (!response.isJson()) {
            ChatRefusal.from(response)?.let { throw it }
            throw ApiException(
                statusCode = response.status.value,
                message = "Server returned an unexpected response when starting the chat. " +
                    "This usually indicates a backend version incompatibility — please check " +
                    "that the server is running a supported LibreChat release.",
            )
        }
        return try {
            response.body()
        } catch (e: NoTransformationFoundException) {
            throw ApiException(
                statusCode = response.status.value,
                message = "Server returned an unexpected response shape when starting the chat. " +
                    "This usually indicates a backend version incompatibility — please check " +
                    "that the server is running a supported LibreChat release.",
                cause = e,
            )
        }
    }

    /**
     * POST /api/agents/chat/abort — asks the server to stop the in-flight turn.
     *
     * The response is only an ack (`{ success, aborted }`); it does NOT carry the turn. The
     * server ends the run by emitting a `final` frame flagged `aborted` over the SSE stream the
     * client is already collecting, so callers must keep that stream open and let the turn
     * finalize through the normal event flow.
     *
     * A null [streamId] is sent as `conversationId = "new"` — the placeholder that unlocks the
     * route's user-scoped fallback, which aborts one of the caller's active jobs. That is what
     * makes Stop work before the `created` event has assigned a conversation id.
     *
     * It must NOT be sent as an empty `abortKey` — see [ChatAbortRequest.abortKey]. `"new"` is
     * equally correct against older servers: they skipped it when choosing a job id and then took
     * the same fallback unconditionally.
     *
     * [generationCreatedAt] fences the abort to that run; see [ChatAbortRequest.generationCreatedAt].
     */
    suspend fun abortChat(streamId: String?, isTemporary: Boolean, generationCreatedAt: Long?): ChatAbortResponse =
        client.post {
            url { path("api/agents/chat/abort") }
            setBody(
                ChatAbortRequest(
                    abortKey = streamId?.takeIf { it.isNotEmpty() },
                    conversationId = streamId?.takeIf { it.isNotEmpty() } ?: NEW_CONVERSATION_PLACEHOLDER,
                    endpoint = "agents",
                    isTemporary = isTemporary,
                    generationCreatedAt = generationCreatedAt,
                ),
            )
        }.body()

    /**
     * POST /api/agents/chat/resume — resolves a run paused for human review (v0.8.8 HITL).
     *
     * Like [abortChat] this only acks: the resumed turn continues over the SSE stream already
     * open for the conversation, so callers must keep collecting it rather than opening a new one.
     *
     * The body replays the paused turn's agent selection because the route re-derives the
     * endpoint option and compares it against the fingerprint pinned at pause time — see
     * [ChatResumeRequest]. Failure modes worth distinguishing upstream: 409 (stale actionId or the
     * pause already resolved/expired), 403 (a different agent/config than the one that paused).
     * The route also runs the message limiters and moderation (an answer is user text), which
     * refuse the way [startChat]'s do — see [ChatRefusal].
     */
    suspend fun resumeChat(request: ChatResumeRequest): ChatResumeResponse =
        client.post {
            url { path("api/agents/chat/resume") }
            setBody(request)
        }.bodyUnlessRefused()

    /**
     * POST /api/agents/chat/steer — queues instruction text for injection into the live run
     * (v0.8.8 mid-run steering).
     *
     * Accepted is 202 *queued*, not applied: the run injects at its next tool-batch boundary and
     * announces it with `on_steer_applied` over the SSE stream the caller already holds.
     *
     * Every rejection carries a `code` (404 `NO_ACTIVE_RUN`, 409/429/501 for a run that is alive
     * but unreachable). The caller re-homes the text into the follow-up queue regardless of which
     * one it is, so the codes are diagnostic rather than a branch point. All surface as an
     * `ApiException` whose `body` carries the code; nothing here interprets them. So does a
     * refusal by the route's message limiters or moderation, which arrives as a 200 — see
     * [ChatRefusal].
     */
    /**
     * POST /api/agents/chat/compact (0.8.10-rc1) — queues a compaction into the live run, which
     * summarizes at its next safe point. 202 `{queued:true}`; refusals carry a `code`
     * (`NO_ACTIVE_RUN`, `RUN_REPLACED`, `COMPACTION_NOT_AVAILABLE`, `COMPACTION_DISABLED`).
     */
    suspend fun queueCompaction(request: QueueCompactionRequest) {
        client.post {
            url { path("api/agents/chat/compact") }
            setBody(request)
        }
    }

    suspend fun steerChat(request: SteerRequest): SteerResponse =
        client.post {
            url { path("api/agents/chat/steer") }
            setBody(request)
        }.bodyUnlessRefused()

    /**
     * POST /api/agents/chat/steer/cancel — withdraws a steer that has not been injected yet.
     *
     * `{removed:false}` is a success, not a failure: the cancel simply lost its race. The route
     * sits behind the steer route's message limiters, whose refusal arrives as a 200 — see
     * [ChatRefusal].
     */
    suspend fun cancelSteer(request: SteerCancelRequest): SteerCancelResponse =
        client.post {
            url { path("api/agents/chat/steer/cancel") }
            setBody(request)
        }.bodyUnlessRefused()

    /**
     * POST /api/agents/chat/steer/arm — upgrades a still-queued steer to an interrupt in place.
     *
     * `{armed:false}` is a success: the steer already went in, was cancelled, or the run ended;
     * `code: PREEMPT_UNSUPPORTED` says the run can't be interrupted. Behind the same limiters as
     * cancel, so a refusal can arrive as a 200 — see [ChatRefusal].
     */
    suspend fun armSteer(request: SteerArmRequest): SteerArmResponse =
        client.post {
            url { path("api/agents/chat/steer/arm") }
            setBody(request)
        }.bodyUnlessRefused()

    /**
     * GET /api/agents/chat/status/:conversationId — is a run still alive for this conversation?
     *
     * Can answer **503 `SERVER_NOT_READY` with `Retry-After: 1`**, and does so regardless of the
     * negotiated generation protocol. That is a transient race — the route re-reads the job up to
     * three times to check the resume snapshot belongs to the same generation epoch, and reports
     * not-ready while that has not settled or while the terminal owner is still persisting. It is
     * NOT evidence the run ended, so a caller must retry it a bounded number of times before
     * concluding anything; `ChatRepository.checkStreamStatus` owns that loop.
     */
    suspend fun getChatStatus(conversationId: String): ChatStatusResponse =
        client.get {
            url { path("api/agents/chat/status/$conversationId") }
        }.body()

    /** GET /api/agents/chat/active — ids of the caller's conversations with a live generation job. */
    suspend fun getActiveJobs(): ActiveJobsResponse =
        client.get {
            url { path("api/agents/chat/active") }
        }.body()

    companion object {
        /**
         * The literal the generation routes accept in place of a conversation id that does not
         * exist yet. Not a sentinel this app invented — the server matches on this exact string.
         */
        const val NEW_CONVERSATION_PLACEHOLDER = "new"
    }
}
