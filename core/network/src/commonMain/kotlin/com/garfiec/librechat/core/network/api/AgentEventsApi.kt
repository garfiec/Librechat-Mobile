package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.events.CreateEventAutomationRequest
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventConnectionsResponse
import com.garfiec.librechat.core.model.events.EventGrantStates
import com.garfiec.librechat.core.model.events.EventRunQueued
import com.garfiec.librechat.core.model.events.EventRunReceipt
import com.garfiec.librechat.core.model.events.EventRunsResponse
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.model.events.EventWatchesResponse
import com.garfiec.librechat.core.model.events.RunEventRequest
import com.garfiec.librechat.core.model.events.SetEventEnabledRequest
import com.garfiec.librechat.core.model.events.TestEventRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.path
import kotlinx.serialization.json.JsonObject

/**
 * Agent events (0.9.0-rc1, behind `AGENT_EVENTS` USE): the pull requests a conversation follows, and
 * the caller's own event automations. Writing one, running it and allowing it tools also need CREATE;
 * testing it, deleting it and revoking its tools don't.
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

    /** `GET /api/agents/events/subscriptions`: every automation of the caller, newest change first. */
    suspend fun subscriptions(): EventSubscriptionsResponse =
        client.get { url { path("api/agents/events/subscriptions") } }.body()

    /** `GET /api/agents/events/connections`: the sources shared with the caller. */
    suspend fun connections(): EventConnectionsResponse =
        client.get { url { path("api/agents/events/connections") } }.body()

    /** `GET /api/agents/events/subscriptions/grants`: the tool access state of each. */
    suspend fun grantStates(): EventGrantStates =
        client.get { url { path("api/agents/events/subscriptions/grants") } }.body()

    /** 409 `subscription_conflict` when it changed since [request]'s revision. */
    suspend fun setEnabled(id: String, request: SetEventEnabledRequest): EventSubscription =
        client.patch {
            url { subscription(id) }
            setBody(request)
        }.body()

    /** Not safe to repeat: the server has no way to tell a retry from a second automation. */
    suspend fun create(request: CreateEventAutomationRequest): EventSubscription =
        client.post {
            url { path("api/agents/events/subscriptions") }
            setBody(request)
        }.body()

    /** [body] from [com.garfiec.librechat.core.model.events.EventAutomationEdit.toBody]. */
    suspend fun update(id: String, body: JsonObject): EventSubscription =
        client.patch {
            url { subscription(id) }
            setBody(body)
        }.body()

    /** Runs a made-up event through the saved rules; starts nothing. */
    suspend fun test(id: String, request: TestEventRequest): EventTestResult =
        client.post {
            url { subscription(id, "test") }
            setBody(request)
        }.body()

    suspend fun run(id: String, request: RunEventRequest): EventRunQueued =
        client.post {
            url { subscription(id, "run") }
            setBody(request)
        }.body()

    suspend fun runReceipt(id: String, key: String): EventRunReceipt =
        client.get { url { subscription(id, "runs", key) } }.body()

    suspend fun deleteSubscription(id: String) {
        client.delete { url { subscription(id) } }
    }

    /** The latest five, or fewer where the admin allows fewer: a `limit` above that is refused, so none is sent. */
    suspend fun runs(id: String): EventRunsResponse = client.get { url { subscription(id, "runs") } }.body()

    /** What events did for [id], or for every automation of the caller; [before] is a page's `next`, unchanged. */
    suspend fun activity(id: String?, before: String?): EventActivityPage =
        client.get {
            url { if (id == null) path("api/agents/events/activity") else subscription(id, "activity") }
            parameter("before", before)
        }.body()

    suspend fun grant(id: String): ScheduleMcpConsentView = client.get { url { subscription(id, "grant") } }.body()

    /** [body] from `confirmRunGrantBody`. */
    suspend fun confirmGrant(id: String, body: JsonObject): ScheduleMcpConsentView =
        client.post {
            url { subscription(id, "grant") }
            setBody(body)
        }.body()

    suspend fun revokeGrant(id: String, request: RevokeScheduleMcpConsentRequest) {
        client.delete {
            url { subscription(id, "grant") }
            setBody(request)
        }
    }

    private fun URLBuilder.subscription(id: String, vararg rest: String) {
        appendPathSegments(listOf("api", "agents", "events", "subscriptions", id) + rest, encodeSlash = true)
    }
}
