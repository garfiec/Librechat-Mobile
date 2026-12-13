package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.handoff.HandoffConfirmation
import com.garfiec.librechat.core.model.handoff.HandoffConfirmationRequest
import com.garfiec.librechat.core.model.handoff.HandoffDraft
import com.garfiec.librechat.core.model.handoff.HandoffProposal
import com.garfiec.librechat.core.model.handoff.HandoffReceipt
import com.garfiec.librechat.core.network.client.noServerErrorRetry
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.path

/**
 * Session handoff (0.8.10-rc1): copy a chat's branch into a new chat another agent continues. The
 * whole router answers 404 unless `/api/config` serves `sessionHandoff: true`, so nothing here is
 * called without it. Bodies are bare JSON, not `arg`-wrapped.
 */
class SessionHandoffApi(
    private val client: HttpClient,
) {
    suspend fun propose(draft: HandoffDraft): HandoffProposal =
        client.post {
            url { path("api/agents/session-handoff/proposals") }
            contentType(ContentType.Application.Json)
            setBody(draft)
        }.body()

    /** Copies the branch and, when the target can run, starts its turn. Never re-sent on failure. */
    suspend fun confirm(id: String, input: String): HandoffConfirmation =
        client.post {
            url { path("api/agents/session-handoff/confirmations") }
            contentType(ContentType.Application.Json)
            setBody(HandoffConfirmationRequest(id, input))
        }.body()

    /** Polled while the copy is made; the caller has its own backoff. */
    suspend fun receipt(id: String): HandoffReceipt =
        client.get {
            url {
                path("api/agents/session-handoff/receipts")
                appendPathSegments(id)
            }
            noServerErrorRetry()
        }.body()
}
