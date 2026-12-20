package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.events.EventWatchesResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.appendPathSegments
import io.ktor.http.path

/**
 * The agent events surface the chat reads (0.8.10-rc1, behind `AGENT_EVENTS` USE): the pull
 * requests a conversation follows. Setting events up is web-only.
 */
class AgentEventsApi(private val client: HttpClient) {
    /** `GET /api/agents/events/watches?conversationId=`: the caller's watches on one conversation. */
    suspend fun watches(conversationId: String): EventWatchesResponse =
        client.get {
            url { path("api/agents/events/watches") }
            parameter("conversationId", conversationId)
        }.body()

    /** `DELETE /api/agents/events/watches/:id`: 204; 404 `watch_not_found` when it already ended. */
    suspend fun stopWatch(id: String) {
        client.delete {
            url { appendPathSegments(listOf("api", "agents", "events", "watches", id), encodeSlash = true) }
        }
    }
}
