package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.request.AddPromptToGroupRequest
import com.garfiec.librechat.core.model.request.CreatePromptData
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/**
 * Pins the wire shapes of the two prompt routes whose request and response bodies do not match the
 * bare-object convention the rest of `PromptsApi` follows, and of the group lists the prompt surfaces
 * load.
 *
 * The add and promote bodies below are live captures from a v0.8.7 server. This has to live at
 * `:core:network`: no test above it can see a JSON key, so a mismatch here compiles, type-checks,
 * and surfaces only as a `Result.Error` the UI handles correctly.
 */
class PromptsApiWireShapeTest {

    private lateinit var lastRequest: HttpRequestData

    private fun api(responseBody: String, status: HttpStatusCode = HttpStatusCode.OK): PromptsApi {
        val engine = MockEngine { request ->
            lastRequest = request
            respond(
                content = responseBody,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(librechatJson) }
            // Mirrors production's defaultRequest, which is what makes the body serialize as JSON.
            defaultRequest { contentType(ContentType.Application.Json) }
        }
        return PromptsApi(client, librechatJson)
    }

    private fun sentBody(): String = (lastRequest.body as TextContent).text

    private val addRequest = AddPromptToGroupRequest(
        prompt = CreatePromptData(prompt = "EDITED BODY", type = "text"),
    )

    /** A live 200 from `POST /api/prompts/groups/{id}/prompts`. */
    private val addResponse = """
        {"prompt":{"groupId":"6a7d506cfee2d387a18fc986","author":"6a797e6b09dd4560d08b49d6",
        "prompt":"EDITED BODY","type":"text","_id":"6a7d506df4113f7e6c7140bc",
        "createdAt":"2026-08-13T05:04:45.855Z","updatedAt":"2026-08-13T05:04:45.855Z","__v":0}}
    """.trimIndent().replace("\n", "")

    @Test
    fun `adding a version nests the body under prompt`() = runTest {
        api(addResponse).addPromptToGroup("g-1", addRequest)

        // The route reads req.body.prompt.prompt. Sent flat, req.body.prompt is the text itself and
        // the route answers 400 — which makes every body edit in the app impossible, on any server.
        val body = Json.parseToJsonElement(sentBody()).jsonObject
        val nested = body["prompt"]!!.jsonObject
        assertThat(nested["prompt"]!!.jsonPrimitive.content).isEqualTo("EDITED BODY")
        assertThat(nested["type"]!!.jsonPrimitive.content).isEqualTo("text")
    }

    @Test
    fun `adding a version unwraps the prompt the server answers with`() = runTest {
        val added = api(addResponse).addPromptToGroup("g-1", addRequest)

        // savePrompt returns { prompt: … }, not a bare Prompt. The id is the point: it is the only
        // place the new version's id appears, and promoting it to production needs it.
        assertThat(added.id).isEqualTo("6a7d506df4113f7e6c7140bc")
        assertThat(added.prompt).isEqualTo("EDITED BODY")
        assertThat(added.groupId).isEqualTo("6a7d506cfee2d387a18fc986")
    }

    @Test(expected = Exception::class)
    fun `a failed add reports failure even though the route answers 200`() = runTest {
        // savePrompt answers { message: "Error saving prompt" } — still HTTP 200 — when the write
        // fails. Nothing above this can tell that from a success, so the decode has to: a nullable
        // prompt hands the caller a success carrying nothing, and it promotes on the strength of it.
        api("""{"message":"Error saving prompt"}""").addPromptToGroup("g-1", addRequest)
    }

    @Test
    fun `promoting a version sends no body and decodes none`() = runTest {
        // The route promotes req.params.promptId and never reads req.body, so a body naming a
        // different prompt is silently ignored while reading as though it chose which version
        // went live.
        api("""{"message":"Prompt production made successfully"}""").updatePromptProductionTag("p-2")

        assertThat(lastRequest.body).isNotInstanceOf(TextContent::class.java)
        assertThat(lastRequest.url.encodedPath).isEqualTo("/api/prompts/p-2/tags/production")
    }

    @Test
    fun `promoting a version tolerates the message body the route answers with`() = runTest {
        // The response is { message: … }, not the prompt. Decoding it as a Prompt throws
        // MissingFieldException, turning an accepted promotion into a Result.Error — which skips
        // the repository's revision bump, leaving the `/` picker on the superseded body.
        api("""{"message":"Prompt production made successfully"}""").updatePromptProductionTag("p-2")
    }

    /**
     * `GET /api/prompts/all`, built from the server's list projection plus the `productionPrompt`
     * and `isPublic` it attaches (not a live capture). A bare array, not the `/groups` envelope.
     */
    private val allResponse = """
        [{"_id":"6a7d506cfee2d387a18fc986","name":"Summarize","numberOfGenerations":7,
        "oneliner":"Short summary","category":"writing","productionId":"6a7d506df4113f7e6c7140bc",
        "author":"6a797e6b09dd4560d08b49d6","authorName":"Author",
        "createdAt":"2026-08-13T05:04:45.855Z","updatedAt":"2026-08-14T05:04:45.855Z",
        "productionPrompt":{"prompt":"Summarize this: {{text}}"},"isPublic":false}]
    """.trimIndent().replace("\n", "")

    @Test
    fun `the full list decodes every field the library sorts and filters on`() = runTest {
        val groups = api(allResponse).getAllPromptGroups()

        // Both lists decode through PromptGroup: the library sorts by numberOfGenerations and
        // updatedAt, filters by category, and shows productionPrompt as the body — a key renamed
        // here breaks those silently, not loudly.
        val group = groups.single()
        assertThat(lastRequest.url.encodedPath).isEqualTo("/api/prompts/all")
        assertThat(group.numberOfGenerations).isEqualTo(7)
        assertThat(group.updatedAt).isEqualTo("2026-08-14T05:04:45.855Z")
        assertThat(group.category).isEqualTo("writing")
        assertThat(group.productionPrompt?.prompt).isEqualTo("Summarize this: {{text}}")
    }

    @Test
    fun `an empty library decodes to an empty list`() = runTest {
        assertThat(api("[]").getAllPromptGroups()).isEmpty()
    }

    /**
     * A page of `GET /api/prompts/groups` as a v0.8.9 server sends it with `filters.prompts` blocking
     * the group's production body: the envelope's page fields are strings, and the group is kept
     * with its body redacted.
     */
    private val libraryPage = """
        {"promptGroups":[{"_id":"6a7d506cfee2d387a18fc986","name":"Deploy checklist",
        "numberOfGenerations":0,"oneliner":"Blocked body","category":"fx",
        "productionId":"6a7d506df4113f7e6c7140bc","author":"6a797e6b09dd4560d08b49d6",
        "authorName":"Author","productionPrompt":{"prompt":"","contentFilterBlocked":true}}],
        "pageNumber":"1","pageSize":"100","pages":"1","has_more":true,"after":"c1"}
    """.trimIndent().replace("\n", "")

    @Test
    fun `the library page asks for a full page after the cursor and decodes a redacted group`() = runTest {
        val api = api(libraryPage)

        val first = api.getPromptGroupsPage(cursor = null)
        // The route answers 500 without a page size, and caps it at 100.
        assertThat(lastRequest.url.encodedPath).isEqualTo("/api/prompts/groups")
        assertThat(lastRequest.url.parameters["pageSize"]).isEqualTo("100")
        assertThat(lastRequest.url.parameters.contains("cursor")).isFalse()

        val group = first.promptGroups.single()
        assertThat(group.name).isEqualTo("Deploy checklist")
        assertThat(group.productionPrompt?.prompt).isEmpty()
        assertThat(group.productionPrompt?.contentFilterBlocked).isTrue()
        assertThat(first.hasMore).isTrue()
        assertThat(first.after).isEqualTo("c1")

        api.getPromptGroupsPage(cursor = "c1")
        assertThat(lastRequest.url.parameters["cursor"]).isEqualTo("c1")
        assertThat(lastRequest.url.parameters["pageSize"]).isEqualTo("100")
    }

    /** `GET /api/prompts/groups/{id}/revisions`, built from upstream `TPromptRevisionChoicesResponse` (not a live capture). */
    @Test
    fun `revisions decode both sources and refuse a body without the list`() = runTest {
        val native = api(
            """{"source":"native","groupId":"g-1","revisions":[""" +
                """{"source":"native","promptId":"p-2","version":2,"isProduction":true},""" +
                """{"source":"native","promptId":"p-1","version":1,"isProduction":false}]}""",
        ).getPromptGroupRevisions("g-1")
        assertThat(lastRequest.url.encodedPath).isEqualTo("/api/prompts/groups/g-1/revisions")
        assertThat(native.revisions.map { it.promptId to it.isProduction })
            .containsExactly("p-2" to true, "p-1" to false).inOrder()

        val langfuse = api("""{"source":"langfuse","groupId":"g-2","revisions":[{"source":"langfuse","version":4}]}""")
            .getPromptGroupRevisions("g-2")
        assertThat(langfuse.revisions.single().version).isEqualTo(4)
        assertThat(langfuse.revisions.single().promptId).isNull()

        val failure = runCatching { api("""{"source":"native","groupId":"g-1"}""").getPromptGroupRevisions("g-1") }
        assertThat(failure.isFailure).isTrue()
    }
}
