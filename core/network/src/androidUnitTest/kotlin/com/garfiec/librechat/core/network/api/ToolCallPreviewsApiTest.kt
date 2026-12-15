package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.request.BranchMessageRequest
import com.garfiec.librechat.core.model.request.CreateMessageRequest
import com.garfiec.librechat.core.model.request.ForkConversationRequest
import com.garfiec.librechat.core.network.client.configureRetryPolicy
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.accept
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** Wire shape of the v0.8.9-rc1 tool-call preview opt-in, the full-part route and the full reads and writes. */
class ToolCallPreviewsApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(body: String): HttpClient = HttpClient(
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
    }

    @Test
    fun `a load asks for previews only when told to`() = runTest {
        val api = MessagesApi(client("[]"))
        api.getMessages("conv-1", toolPreviews = true)
        api.getMessages("conv-1", toolPreviews = false)
        assertThat(requests[0].url.encodedPath).isEqualTo("/api/messages/conv-1")
        assertThat(requests[0].url.parameters["toolPreviews"]).isEqualTo("1")
        assertThat(requests[1].url.parameters.contains("toolPreviews")).isFalse()
    }

    @Test
    fun `the export's full read asks for no previews and is not retried`() = runTest {
        val api = MessagesApi(
            HttpClient(
                MockEngine { request ->
                    requests += request
                    respond("[]", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ) {
                install(ContentNegotiation) { json(librechatJson) }
                install(HttpRequestRetry) { configureRetryPolicy() }
            },
        )
        api.getMessagesOnce("conv-1")
        assertThat(requests).hasSize(1)
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/messages/conv-1")
        assertThat(requests.single().url.parameters.contains("toolPreviews")).isFalse()
    }

    @Test
    fun `the raw read asks for no previews and keeps fields the client doesn't model`() = runTest {
        val api = MessagesApi(client("""[{"messageId":"m1","someServerField":{"x":1}}]"""))
        val messages = api.getRawMessages("conv-1")
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/messages/conv-1")
        assertThat(requests.single().url.parameters.contains("toolPreviews")).isFalse()
        assertThat(messages.single()["someServerField"].toString()).isEqualTo("""{"x":1}""")
    }

    @Test
    fun `a created message names its conversation in the body and always says whether it is temporary`() = runTest {
        val api = MessagesApi(client("{}"))
        api.createMessage(
            "conv-1",
            CreateMessageRequest(
                conversationId = "conv-1",
                messageId = "m1",
                parentMessageId = "m0",
                isCreatedByUser = false,
                text = "hi",
                isTemporary = true,
            ),
        )
        val request = requests.single()
        assertThat(request.method.value).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/api/messages/conv-1")
        val body = librechatJson.parseToJsonElement((request.body as TextContent).text).jsonObject
        assertThat(body["conversationId"]?.jsonPrimitive?.content).isEqualTo("conv-1")
        assertThat(body["isTemporary"]?.jsonPrimitive?.boolean).isTrue()
        assertThat(body["isCreatedByUser"]?.jsonPrimitive?.boolean).isFalse()
        assertThat(body.containsKey("content")).isFalse()
    }

    @Test
    fun `the part route encodes every id and omits empty scope`() = runTest {
        val api = MessagesApi(
            client("""{"conversationId":"c/1","messageId":"m 1","partIndex":3,"tool_call":{"id":"call|x","output":"full"}}"""),
        )
        val response = api.getToolCallPart(
            conversationId = "c/1",
            messageId = "m 1",
            partIndex = 3,
            toolCallId = "call|x&y",
            stepId = "",
            agentId = null,
        )
        val request = requests.single()
        assertThat(request.url.encodedPath).isEqualTo("/api/messages/c%2F1/m%201/parts/3")
        assertThat(request.url.parameters["toolCallId"]).isEqualTo("call|x&y")
        assertThat(request.url.parameters.contains("stepId")).isFalse()
        assertThat(request.url.parameters.contains("agentId")).isFalse()
        assertThat(response.toolCall.output).isEqualTo("full")
    }

    @Test
    fun `the part route sends step and agent when present`() = runTest {
        val api = MessagesApi(client("""{"tool_call":{"id":"a"}}"""))
        api.getToolCallPart("c", "m", 0, "a", stepId = "step_1", agentId = "agent_x____1")
        val parameters = requests.single().url.parameters
        assertThat(parameters["stepId"]).isEqualTo("step_1")
        assertThat(parameters["agentId"]).isEqualTo("agent_x____1")
    }

    @Test
    fun `fork, duplicate and shared fork opt in to previews`() = runTest {
        val convos = ConversationsApi(client("""{"conversation":{"conversationId":"c2"},"messages":[]}"""))
        convos.forkConversation(ForkConversationRequest(conversationId = "c", messageId = "m"))
        ConversationsApi(client("""{"conversation":{"conversationId":"c3"},"messages":[]}""")).duplicateConversation("c", null)
        ShareApi(client("""{"conversation":{"conversationId":"c4"},"messages":[]}""")).forkSharedConversation("share-1")
        assertThat(requests.map { it.url.parameters["toolPreviews"] }).containsExactly("1", "1", "1")
    }

    @Test
    fun `duplicate returns the copy from the server's conversation and messages wrapper`() = runTest {
        val api = ConversationsApi(
            client(
                """{"conversation":{"conversationId":"c3","title":"Copy of x"},"messages":[{"messageId":"m1","text":"hello"}]}""",
            ),
        )
        assertThat(api.duplicateConversation("c", "Copy of x").conversationId).isEqualTo("c3")
    }

    @Test
    fun `branch opts in to previews`() = runTest {
        val api = MessagesApi(client("""{"messageId":"m2","conversationId":"c"}"""))
        api.branchMessage(BranchMessageRequest(conversationId = "c", messageId = "m", agentId = "a"))
        assertThat(requests.single().url.parameters["toolPreviews"]).isEqualTo("1")
    }

    @Test
    fun `the subagent-calls lookup sends the files as a JSON array without blank scopes`() = runTest {
        val api = MessagesApi(
            client("""{"parts":[{"toolCallId":"sub-1","agentId":"agent_a","calls":[{"id":"child-1","agentId":"agent_child"}]}]}"""),
        )
        val response = api.getSubagentAttachmentCalls(
            conversationId = "c/1",
            messageId = "m1",
            files = listOf(
                com.garfiec.librechat.core.model.response.SubagentAttachmentFile("child-1", agentId = "agent_child", stepId = ""),
            ),
        )

        assertThat(requests.single().url.encodedPath).isEqualTo("/api/messages/c%2F1/m1/subagent-calls")
        assertThat(requests.single().url.parameters["files"]).isEqualTo("""[{"toolCallId":"child-1","agentId":"agent_child"}]""")
        assertThat(response.parts.single().calls.single().id).isEqualTo("child-1")
        assertThat(response.parts.single().agentId).isEqualTo("agent_a")
    }

    @Test
    fun `a playground insert sends the strict body with a null revision`() = runTest {
        val api = MessagesApi(client("""{"messageId":"new-1"}"""))
        val id = api.insertPlayground(
            "conv-1",
            com.garfiec.librechat.core.model.playground.PlaygroundInsertRequest(
                requestId = "req-1",
                revision = null,
                role = "user",
                text = "hi",
                parentMessageId = "m1",
            ),
        ).messageId

        assertThat(id).isEqualTo("new-1")
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/messages/playground/conv-1")
        val body = (requests.single().body as io.ktor.http.content.TextContent).text
        assertThat(librechatJson.parseToJsonElement(body)).isEqualTo(
            librechatJson.parseToJsonElement(
                """{"requestId":"req-1","revision":null,"role":"user","text":"hi","action":"insert","parentMessageId":"m1"}""",
            ),
        )
    }
}
