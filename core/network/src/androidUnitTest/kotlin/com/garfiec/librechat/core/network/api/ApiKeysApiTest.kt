package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.request.CreateApiKeyRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.confirmRunGrantBody
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.accept
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Wire shapes of the API keys' per-agent MCP grant routes (0.9.0-rc1). None is `arg`-wrapped. */
class ApiKeysApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun api(body: String) = ApiKeysApi(
        HttpClient(
            MockEngine { request ->
                requests += request
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ) {
            install(ContentNegotiation) { json(librechatJson) }
            defaultRequest {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
            }
        },
    )

    private fun HttpRequestData.bodyText(): String =
        (body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

    @Test
    fun `the list says whether keys need grants, and the agents list unwraps`() = runTest {
        assertThat(api("""{"keys":[],"grants":true}""").listApiKeys().grants).isTrue()
        val agents = api("""{"agents":[{"id":"agent_a","name":"Helper"},{"id":"agent_b","name":null}]}""").listGrantAgents()
        assertThat(requests.last().url.encodedPath).isEqualTo("/api/api-keys/agents")
        assertThat(agents.agents.map { it.id }).containsExactly("agent_a", "agent_b").inOrder()
        assertThat(agents.agents[1].name).isNull()
    }

    @Test
    fun `a grant is read and confirmed under the key and agent`() = runTest {
        val view = api("""{"state":"missing","targets":[]}""").getMcpGrant("key 1", "agent_a")
        assertThat(requests.last().method).isEqualTo(HttpMethod.Get)
        assertThat(requests.last().url.encodedPath).isEqualTo("/api/api-keys/key%201/agents/agent_a/mcp-consent")
        assertThat(view.state).isEqualTo("missing")

        val choice =
            ScheduleAuthorization(offerDigest = "d1", lifetimeHours = 1, allow = mapOf("github" to listOf("search")))
        api("""{"state":"active"}""").confirmMcpGrant("k1", "agent_a", confirmRunGrantBody(choice))
        assertThat(requests.last().method).isEqualTo(HttpMethod.Post)
        assertThat(requests.last().bodyText()).contains("\"expectedRevision\":null")
    }

    @Test
    fun `revoke sends the revision it revokes`() = runTest {
        api("").revokeMcpGrant("k1", "agent_a", RevokeScheduleMcpConsentRequest("rev-1"))
        assertThat(requests.last().method).isEqualTo(HttpMethod.Delete)
        assertThat(requests.last().bodyText()).isEqualTo("""{"expectedRevision":"rev-1"}""")
    }

    @Test
    fun `a key sends the own-chats limit only when chosen, and reads it back`() = runTest {
        val answer = """{"id":"k1","name":"CI","keyPrefix":"sk-1","ownChatsOnly":true}"""
        api(answer).createApiKey(CreateApiKeyRequest(name = "CI"))
        assertThat(requests.last().bodyText()).isEqualTo("""{"name":"CI"}""")
        val created = api(answer).createApiKey(CreateApiKeyRequest(name = "CI", ownChatsOnly = true))
        assertThat(requests.last().bodyText()).isEqualTo("""{"name":"CI","ownChatsOnly":true}""")
        assertThat(created.ownChatsOnly).isTrue()
    }
}
