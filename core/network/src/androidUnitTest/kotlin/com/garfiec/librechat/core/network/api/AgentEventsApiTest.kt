package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.events.SetEventEnabledRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.confirmRunGrantBody
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentEventsApiTest {

    private val sent = mutableListOf<String>()

    private fun api(answer: String) = AgentEventsApi(
        HttpClient(
            MockEngine { request ->
                sent += "${request.method.value} ${request.url.encodedPathAndQuery} ${request.body.toByteArray().decodeToString()}".trim()
                respond(answer, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ) {
            install(ContentNegotiation) { json(librechatJson) }
            defaultRequest { contentType(ContentType.Application.Json) }
        },
    )

    @Test
    fun `the list reads limits, conditions and a server's pause, and keeps kinds it doesn't know`() = runTest {
        val answer = api(
            """{"subscriptions":[{"id":"s1","user":"u","connection":"c1","agentId":"a1","events":["new.event"],
            "filters":{"repositories":["acme/app"]},"when":{"match":"all","rules":[{"field":"bot","op":"is","value":false}]},
            "target":"new","group":{"by":"item","only":true},"after":[{"kind":"reply"}],"prompt":"Do it","actors":"write",
            "bots":false,"cap":{"perHour":5},"window":{"ms":30000},"enabled":false,"watch":false,"revision":7,
            "suspended":{"reason":"failures","at":"2026-12-01T00:00:00.000Z","failures":5}}],
            "recorded":false,"actors":["any"],"placeholders":true,"rules":20}""",
        ).subscriptions()

        val automation = answer.subscriptions.single()
        assertThat(automation.events).containsExactly("new.event")
        assertThat(automation.filters.repositories).containsExactly("acme/app")
        assertThat(automation.conditionCount).isEqualTo(1)
        assertThat(automation.suspended?.failures).isEqualTo(5)
        assertThat(automation.isOn).isFalse()
        assertThat(answer.recorded).isFalse()
        assertThat(answer.actors).containsExactly("any")
    }

    @Test
    fun `writes send exactly what the strict routes take`() = runTest {
        val api = api("""{"id":"s1"}""")

        api.setEnabled("s1", SetEventEnabledRequest(enabled = false, expectedRevision = 0))
        api.confirmGrant("s1", confirmRunGrantBody(ScheduleAuthorization("d", lifetimeHours = 24, allow = emptyMap())))
        api.revokeGrant("s1", RevokeScheduleMcpConsentRequest("r1"))
        api.deleteSubscription("s1")

        assertThat(sent).containsExactly(
            """PATCH /api/agents/events/subscriptions/s1 {"enabled":false,"expectedRevision":0}""",
            """POST /api/agents/events/subscriptions/s1/grant {"offerDigest":"d","lifetimeHours":24,"allow":{},"expectedRevision":null}""",
            """DELETE /api/agents/events/subscriptions/s1/grant {"expectedRevision":"r1"}""",
            "DELETE /api/agents/events/subscriptions/s1",
        ).inOrder()
    }

    @Test
    fun `activity asks for a page by its cursor and reads a run that names no delivery`() = runTest {
        val api = api(
            """{"activity":[{"id":"d1","type":"github.issues.opened","receivedAt":"2026-12-30T10:00:00.000Z",
            "label":"acme/app#12","url":"https://github.com/acme/app/issues/12","actor":"octocat","outcome":"queued",
            "run":{"status":"success","reply":{"status":"failed","code":"gone"}},"agentId":"a1","subscription":"s1"}],
            "next":"b=1&c"}""",
        )

        val page = api.activity(id = null, before = null)
        api.activity(id = "s1", before = page.next)

        assertThat(page.activity.single().run?.reply?.code).isEqualTo("gone")
        assertThat(sent).containsExactly(
            "GET /api/agents/events/activity",
            "GET /api/agents/events/subscriptions/s1/activity?before=b%3D1%26c",
        ).inOrder()
    }
}
