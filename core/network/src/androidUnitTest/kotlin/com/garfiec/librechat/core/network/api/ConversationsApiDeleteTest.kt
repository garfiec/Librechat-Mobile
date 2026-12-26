package com.garfiec.librechat.core.network.api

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

/** Deleting chats, with and without moving their files to Trash. */
class ConversationsApiDeleteTest {

    private val sent = mutableListOf<Pair<String, String>>()

    private fun api(response: String) = ConversationsApi(
        HttpClient(
            MockEngine { request ->
                sent += request.url.encodedPath to request.body.toByteArray().decodeToString()
                respond(response, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
            },
        ) {
            install(ContentNegotiation) { json(librechatJson) }
            defaultRequest { contentType(ContentType.Application.Json) }
        },
    )

    @Test
    fun `a plain delete sends no file flag`() = runTest {
        val api = api("""{"acknowledged":true,"deletedCount":1,"messages":{"deletedCount":2}}""")

        assertThat(api.deleteConversation("c1")).isFalse()
        assertThat(api.deleteAllConversations()).isFalse()

        assertThat(sent).containsExactly(
            "/api/convos" to """{"arg":{"conversationId":"c1"}}""",
            "/api/convos/all" to "",
        ).inOrder()
    }

    @Test
    fun `a delete that trashes files says so in arg and reads whether some are still moving`() = runTest {
        val api = api("""{"acknowledged":true,"deletedCount":1,"filesPending":true}""")

        assertThat(api.deleteConversation("c1", trashFiles = true)).isTrue()
        assertThat(api.deleteAllConversations(trashFiles = true)).isTrue()

        assertThat(sent).containsExactly(
            "/api/convos" to """{"arg":{"conversationId":"c1","trashFiles":true}}""",
            "/api/convos/all" to """{"arg":{"trashFiles":true}}""",
        ).inOrder()
    }
}
