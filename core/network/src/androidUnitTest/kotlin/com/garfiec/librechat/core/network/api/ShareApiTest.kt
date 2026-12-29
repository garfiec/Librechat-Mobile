package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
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
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The wire shapes of reading an artifact through a shared chat or its public link. */
class ShareApiTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val chat = SharedArtifactSource.Chat("S1", "a1", 4)
    private val link = SharedArtifactSource.PublicLink("L1")

    private fun api(response: String): ShareApi {
        val engine = MockEngine { request ->
            requests += request
            respond(response, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        return ShareApi(
            HttpClient(engine) {
                install(ContentNegotiation) { json(librechatJson) }
                defaultRequest { contentType(ContentType.Application.Json) }
            },
        )
    }

    @Test
    fun `an artifact is read through the share it came with`() = runTest {
        val api = api("""{"title":"Q3","kind":"html","url":"https://art/x","expiresAt":"2027-01-01T00:00:00.000Z"}""")

        assertThat(api.getSharedArtifact(chat).url).isEqualTo("https://art/x")
        api.getSharedArtifact(link)
        api.getSharedArtifact(SharedArtifactSource.Chat("S1", "../../user", 4))

        assertThat(requests.map { it.url.encodedPath }).containsExactly(
            "/api/share/S1/artifacts/a1/versions/4",
            "/api/share/artifact/L1",
            "/api/share/S1/artifacts/..%2F..%2Fuser/versions/4",
        ).inOrder()
    }

    @Test
    fun `a place's ticket is posted alone to the same share`() = runTest {
        val api = api("""{"isShown":false}""")

        api.openSharedPlace(chat, "t1")
        api.openSharedPlace(link, "t1")

        assertThat(requests.map { it.url.encodedPath })
            .containsExactly("/api/share/S1/artifacts/embeds", "/api/share/artifact/L1/embeds").inOrder()
        requests.forEach { assertThat((it.body as TextContent).text).isEqualTo("""{"ticket":"t1"}""") }
    }
}
