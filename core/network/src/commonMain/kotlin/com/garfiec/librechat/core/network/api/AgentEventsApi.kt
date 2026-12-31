package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.events.AddEventSourceRequest
import com.garfiec.librechat.core.model.events.AddEventTokenRequest
import com.garfiec.librechat.core.model.events.CreateEventAutomationRequest
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventAppInstall
import com.garfiec.librechat.core.model.events.EventConnectionUsage
import com.garfiec.librechat.core.model.events.EventConnectionsResponse
import com.garfiec.librechat.core.model.events.EventDeadLetterPage
import com.garfiec.librechat.core.model.events.EventGrantStates
import com.garfiec.librechat.core.model.events.EventRunQueued
import com.garfiec.librechat.core.model.events.EventRunReceipt
import com.garfiec.librechat.core.model.events.EventRunsResponse
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSetupConnections
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.EventSources
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.model.events.EventWatchesResponse
import com.garfiec.librechat.core.model.events.InstallEventAppRequest
import com.garfiec.librechat.core.model.events.MarkEventConnectionRequest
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
 * testing it, deleting it and revoking its tools don't. The `setup` routes go by [EventSetupAccess].
 */
@Suppress("TooManyFunctions")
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

    /** 501 `AGENT_EVENTS_NOT_SUPPORTED` on a clustered server. */
    suspend fun setupAccess(): EventSetupAccess = client.get { url { setup("access") } }.body()

    suspend fun setupConnections(): EventSetupConnections = client.get { url { setup("connections") } }.body()

    /** Links good for 10 minutes; the web app's own page finishes the connection. */
    suspend fun installApp(request: InstallEventAppRequest): EventAppInstall =
        client.post {
            url { setup("connections", "install") }
            setBody(request)
        }.body()

    suspend fun connectionUsage(id: String): EventConnectionUsage = client.get { url { setup("connections", id, "usage") } }.body()

    suspend fun markConnection(id: String, request: MarkEventConnectionRequest): EventSetupConnection =
        client.patch {
            url { setup("connections", id) }
            setBody(request)
        }.body()

    /** Not for a personal connection: see [removeToken]. */
    suspend fun removeConnection(id: String) {
        client.delete { url { setup("connections", id) } }
    }

    suspend fun addToken(request: AddEventTokenRequest): EventSetupConnection =
        client.post {
            url { setup("tokens") }
            setBody(request)
        }.body()

    /** For its owner too, who may not manage events. Also deletes the webhooks made with it. */
    suspend fun removeToken(id: String) {
        client.delete { url { setup("tokens", id) } }
    }

    suspend fun sources(): EventSources = client.get { url { setup("sources") } }.body()

    suspend fun addSource(request: AddEventSourceRequest): EventSourceSecret =
        client.post {
            url { setup("sources") }
            setBody(request)
        }.body()

    /** Adds a second secret; both work until [retireSecret]. */
    suspend fun rotateSecret(id: String): EventSourceSecret = client.post { url { setup("sources", id, "rotate") } }.body()

    suspend fun retireSecret(id: String): EventSource = client.post { url { setup("sources", id, "retire") } }.body()

    suspend fun removeSource(id: String) {
        client.delete { url { setup("sources", id) } }
    }

    /** What events did for everyone's automations; managers only. */
    suspend fun everyonesActivity(before: String?): EventActivityPage =
        client.get {
            url { setup("activity") }
            parameter("before", before)
        }.body()

    suspend fun deadLetters(limit: Int, offset: Int): EventDeadLetterPage =
        client.get {
            url { setup("dead") }
            parameter("limit", limit)
            parameter("offset", offset)
        }.body()

    suspend fun requeueLetter(id: String) {
        client.post { url { setup("dead", id, "requeue") } }
    }

    suspend fun dismissLetter(id: String) {
        client.delete { url { setup("dead", id) } }
    }

    private fun URLBuilder.setup(vararg rest: String) {
        appendPathSegments(listOf("api", "agents", "events", "setup") + rest, encodeSlash = true)
    }

    private fun URLBuilder.subscription(id: String, vararg rest: String) {
        appendPathSegments(listOf("api", "agents", "events", "subscriptions", id) + rest, encodeSlash = true)
    }
}
