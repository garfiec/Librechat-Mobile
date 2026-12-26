package com.garfiec.librechat.core.network.api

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
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The `/api/artifacts` wire shapes of artifacts inside artifacts, through the app's JSON settings. */
class ArtifactsApiTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun api(response: String): ArtifactsApi {
        val engine = MockEngine { request ->
            requests += request
            respond(response, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        return ArtifactsApi(
            HttpClient(engine) {
                install(ContentNegotiation) { json(librechatJson) }
                defaultRequest { contentType(ContentType.Application.Json) }
            },
        )
    }

    @Test
    fun `a place's ticket is posted alone and its slot comes back as it was sent`() = runTest {
        val slot = """{"isShown":true,"title":"T","url":"https://art/x","scope":"https://art/","isPlain":true}"""

        val opened = api(slot).openPlace("ticket-1")

        assertThat(opened.toString()).isEqualTo(slot)
        assertThat(requests.single().method).isEqualTo(HttpMethod.Post)
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/artifacts/embeds")
        assertThat((requests.single().body as TextContent).text).isEqualTo("""{"ticket":"ticket-1"}""")
    }

    @Test
    fun `hidden places are read from the version's embeds`() = runTest {
        val hidden = api("""{"places":[{"name":"sales","reason":"no_link"}]}""").hiddenPlaces("a1", "live")

        assertThat(requests.single().url.encodedPath).isEqualTo("/api/artifacts/a1/versions/live/embeds")
        assertThat(hidden.places.single().reason).isEqualTo("no_link")
    }
}
