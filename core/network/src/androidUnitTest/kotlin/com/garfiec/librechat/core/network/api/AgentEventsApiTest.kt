package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.code.CodeWorkspaceSelection
import com.garfiec.librechat.core.model.events.AddEventSourceRequest
import com.garfiec.librechat.core.model.events.AddEventTokenRequest
import com.garfiec.librechat.core.model.events.CreateEventAutomationRequest
import com.garfiec.librechat.core.model.events.EventAction
import com.garfiec.librechat.core.model.events.EventAutomationEdit
import com.garfiec.librechat.core.model.events.EventChange
import com.garfiec.librechat.core.model.events.EventCondition
import com.garfiec.librechat.core.model.events.EventConditions
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.EventWindow
import com.garfiec.librechat.core.model.events.InstallEventAppRequest
import com.garfiec.librechat.core.model.events.MarkEventConnectionRequest
import com.garfiec.librechat.core.model.events.RenewEventGrant
import com.garfiec.librechat.core.model.events.RunEventRequest
import com.garfiec.librechat.core.model.events.SetEventEnabledRequest
import com.garfiec.librechat.core.model.events.TestEventRequest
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
            "bots":false,"cap":{"perHour":5},"window":{"ms":30000,"scope":"group"},"enabled":false,"watch":false,"revision":7,
            "suspended":{"reason":"failures","at":"2026-12-01T00:00:00.000Z","failures":5}}],
            "recorded":false,"actors":["any"],"placeholders":true,"rules":20}""",
        ).subscriptions()

        val automation = answer.subscriptions.single()
        assertThat(automation.events).containsExactly("new.event")
        assertThat(automation.filters["repositories"]).containsExactly("acme/app")
        assertThat(automation.conditions?.rules).hasSize(1)
        assertThat(automation.window?.scope).isEqualTo(EventWindow.ACROSS)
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
    fun `an edit sends only what changed, and null to clear a setting`() = runTest {
        val api = api("""{"id":"s1"}""")

        api.create(CreateEventAutomationRequest("c1", "a1", listOf("webhook.received"), "Go", "any", bots = false))
        api.update("s1", EventAutomationEdit(prompt = "New").toBody(4, RenewEventGrant("d", "r1")))
        api.update("s1", EventAutomationEdit(filters = EventChange(mapOf("labels" to listOf("bug")))).toBody(5, renewal = null))
        val delivery = EventAutomationEdit(
            conditions = EventChange(EventConditions(rules = listOf(EventCondition("bot", "is", "true").toRule()!!))),
            group = EventGroup(EventGroup.EVENT),
            after = EventChange(listOf(EventAction(EventAction.REPLY))),
            window = EventChange(EventWindow(0)),
            watch = true,
            chatProjectId = EventChange("p1"),
            codeWorkspaces = EventChange(listOf(CodeWorkspaceSelection("m1", "w1"))),
        )
        api.update("s1", delivery.toBody(6, renewal = null))
        val cleared = EventAutomationEdit(
            filters = EventChange(null),
            conditions = EventChange(null),
            after = EventChange(null),
            window = EventChange(null),
            chatProjectId = EventChange(null),
            codeWorkspaces = EventChange(null),
        )
        api.update("s1", cleared.toBody(7, renewal = null))

        val path = "/api/agents/events/subscriptions"
        assertThat(sent).containsExactly(
            """POST $path {"connection":"c1","agentId":"a1","events":["webhook.received"],"prompt":"Go","actors":"any","bots":false}""",
            """PATCH $path/s1 {"expectedRevision":4,"prompt":"New","authorization":{"offerDigest":"d","expectedRevision":"r1"}}""",
            """PATCH $path/s1 {"expectedRevision":5,"filters":{"labels":["bug"]}}""",
            """PATCH $path/s1 {"expectedRevision":6,"when":{"match":"all","rules":[{"field":"bot","op":"is","value":true}]},""" +
                """"group":{"by":"event"},"after":[{"kind":"reply"}],"window":{"ms":0},"watch":true,"chatProjectId":"p1",""" +
                """"codeWorkspaces":[{"environmentId":"m1","workspaceId":"w1"}]}""",
            """PATCH $path/s1 {"expectedRevision":7,"filters":null,"when":null,"after":null,"window":null,""" +
                """"chatProjectId":null,"codeWorkspaces":null}""",
        ).inOrder()
    }

    @Test
    fun `a test and a run by hand`() = runTest {
        val api = api(
            """{"key":"manual:1","status":"admitted","conversationId":"chat","matched":true,"input":"Do it","target":"new"}""",
        )

        assertThat(api.test("s1", TestEventRequest("webhook.received")).matched).isTrue()
        val queued = api.run("s1", RunEventRequest(expectedRevision = 0))
        assertThat(api.runReceipt("s1", queued.key).conversationId).isEqualTo("chat")

        assertThat(sent).containsExactly(
            """POST /api/agents/events/subscriptions/s1/test {"type":"webhook.received"}""",
            """POST /api/agents/events/subscriptions/s1/run {"expectedRevision":0}""",
            "GET /api/agents/events/subscriptions/s1/runs/manual:1",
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

    @Test
    fun `setup requests reach their own routes and send only what was given`() = runTest {
        val connection = api("""{"id":"c1","provider":"github","account":{"id":"1","name":"acme"}}""")
        connection.markConnection("c1", MarkEventConnectionRequest("suspended"))
        connection.addToken(AddEventTokenRequest(token = "t"))
        connection.addToken(AddEventTokenRequest(integration = "i1"))
        api("""{"url":"https://a","authorize":"https://b"}""").installApp(InstallEventAppRequest("linear"))
        api("""{"source":{"id":"s1","name":"CI"},"secret":"x"}""").run {
            addSource(AddEventSourceRequest("CI"))
            rotateSecret("s1")
        }
        api("""{"id":"s1","name":"CI"}""").retireSecret("s1")
        api("""{"letters":[],"total":0}""").deadLetters(limit = 20, offset = 40)
        api("""{"activity":[]}""").everyonesActivity("p2")
        api("{}").run {
            removeConnection("c1")
            removeToken("c2")
            removeSource("s1")
            requeueLetter("d1")
            dismissLetter("d1")
        }

        val base = "/api/agents/events/setup"
        assertThat(sent).containsExactly(
            """PATCH $base/connections/c1 {"status":"suspended"}""",
            """POST $base/tokens {"token":"t"}""",
            """POST $base/tokens {"integration":"i1"}""",
            """POST $base/connections/install {"provider":"linear"}""",
            """POST $base/sources {"name":"CI"}""",
            "POST $base/sources/s1/rotate",
            "POST $base/sources/s1/retire",
            "GET $base/dead?limit=20&offset=40",
            "GET $base/activity?before=p2",
            "DELETE $base/connections/c1",
            "DELETE $base/tokens/c2",
            "DELETE $base/sources/s1",
            "POST $base/dead/d1/requeue",
            "DELETE $base/dead/d1",
        ).inOrder()
    }

    @Test
    fun `a token or a secret never prints`() {
        assertThat(AddEventTokenRequest(token = "ghp_x").toString()).doesNotContain("ghp_x")
        assertThat(EventSourceSecret(EventSource("s1"), "whsec_x").toString()).doesNotContain("whsec_x")
    }
}
