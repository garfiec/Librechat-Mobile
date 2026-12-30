package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFileText
import com.garfiec.librechat.core.model.exhibits.LiveCallRequest
import com.garfiec.librechat.core.model.exhibits.LiveCallsRequest
import com.garfiec.librechat.core.model.exhibits.LiveConsentRequest
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutCapability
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
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

/** The `/api/artifacts` wire shapes of artifacts inside artifacts and of live data, through the app's JSON settings. */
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
                install(HttpTimeout) { requestTimeoutMillis = 30_000 }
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
    fun `publishing sends the base version and the given files alone, and waits for a build`() = runTest {
        val detail = """{"artifact":{"artifactId":"a1","currentVersion":4},"version":{"number":4}}"""
        val file = LibraryArtifactFileText("css/site.css", "\uFEFFa{}\r\n")

        val made = api(detail).publish("a1", PublishLibraryArtifactRequest(baseVersion = 3, files = listOf(file)))
        api(detail).publish("a1", PublishLibraryArtifactRequest(3, listOf(file), label = "Bigger title"))

        assertThat(made.version?.number).isEqualTo(4)
        val (plain, noted) = requests.map { (it.body as TextContent).text }
        assertThat(plain).isEqualTo("{\"baseVersion\":3,\"files\":[{\"path\":\"css/site.css\",\"content\":\"\uFEFFa{}\\r\\n\"}]}")
        assertThat(noted).endsWith(""","label":"Bigger title"}""")
        assertThat(requests.first().method).isEqualTo(HttpMethod.Post)
        assertThat(requests.first().url.encodedPath).isEqualTo("/api/artifacts/a1/versions")
        assertThat(requests.first().getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis).isGreaterThan(30_000)
    }

    @Test
    fun `changed details go out alone, and an emptied description as an empty one`() = runTest {
        val artifact = """{"artifactId":"a1","revision":8}"""

        api(artifact).update("a1", UpdateLibraryArtifactRequest(7, description = ""))
        api(artifact).update("a1", UpdateLibraryArtifactRequest(7, title = "New"))

        assertThat(requests.first().method).isEqualTo(HttpMethod.Patch)
        assertThat(requests.first().url.encodedPath).isEqualTo("/api/artifacts/a1")
        assertThat(requests.map { (it.body as TextContent).text })
            .containsExactly("""{"expectedRevision":7,"description":""}""", """{"expectedRevision":7,"title":"New"}""").inOrder()
    }

    @Test
    fun `a version's note is set by its text and removed by an explicit null`() = runTest {
        val noted = api("""{"number":2,"label":"Before the redesign","files":[]}""").label("a1", 2, "Before the redesign")
        api("""{"number":2,"files":[]}""").label("a1", 2, null)

        assertThat(noted.label).isEqualTo("Before the redesign")
        assertThat(requests.first().method).isEqualTo(HttpMethod.Patch)
        assertThat(requests.first().url.encodedPath).isEqualTo("/api/artifacts/a1/versions/2")
        assertThat(requests.map { (it.body as TextContent).text })
            .containsExactly("""{"label":"Before the redesign"}""", """{"label":null}""").inOrder()
    }

    @Test
    fun `a file's address keeps the slashes of its path and encodes everything else`() = runTest {
        val paths = mapOf(
            "css/site.css" to "css/site.css",
            "a b/100%/ü#?.js" to "a%20b/100%25/%C3%BC%23%3F.js",
            "a%2Fb/..c" to "a%252Fb/..c",
        )
        for ((path, encoded) in paths) {
            requests.clear()

            val bytes = api("body").file("a1", 3, path)

            assertThat(requests.single().url.encodedPath).isEqualTo("/api/artifacts/a1/versions/3/files/$encoded")
            assertThat(requests.single().url.encodedQuery).isEmpty()
            assertThat(bytes.decodeToString()).isEqualTo("body")
        }
    }

    @Test
    fun `a path that would leave the version's files is never asked for`() = runTest {
        for (path in listOf("../../../user", "a/../../b", "./a", "/etc/hosts", "a//b", "a/", "", "a\\..\\b")) {
            assertThat(runCatching { api("body").file("a1", 3, path) }.isFailure).isTrue()
        }
        assertThat(requests).isEmpty()
    }

    @Test
    fun `hidden places are read from the version's embeds`() = runTest {
        val hidden = api("""{"places":[{"name":"sales","reason":"no_link"}]}""").hiddenPlaces("a1", "live")

        assertThat(requests.single().url.encodedPath).isEqualTo("/api/artifacts/a1/versions/live/embeds")
        assertThat(hidden.places.single().reason).isEqualTo("no_link")
    }

    @Test
    fun `a page's calls are posted together and their lines come back one by one`() = runTest {
        val lines = api("{\"user\":\"u1\"}\n{\"index\":0,\"ok\":true}\n").liveCalls(
            "a1",
            3,
            LiveCallsRequest(listOf(LiveCallRequest("sales", mapOf("year" to JsonPrimitive(2026))), LiveCallRequest("stock", emptyMap()))),
        ).toList()

        assertThat(lines).containsExactly("""{"user":"u1"}""", """{"index":0,"ok":true}""").inOrder()
        assertThat(requests.single().url.encodedPath).isEqualTo("/api/artifacts/a1/versions/3/calls")
        assertThat((requests.single().body as TextContent).text)
            .isEqualTo("""{"calls":[{"name":"sales","params":{"year":2026}},{"name":"stock","params":{}}]}""")
    }

    @Test
    fun `asking and answering what a page may read waits as long as the server does`() = runTest {
        val api = api("""{"user":"u1","stamp":"s1","isAnswered":false,"offers":[]}""")

        api.liveQuestion("a1", 3)
        api.answerLiveQuestion("a1", 3, LiveConsentRequest("s1", emptyList()))

        assertThat(requests.map { it.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis })
            .containsExactly(Long.MAX_VALUE, Long.MAX_VALUE)
    }

    @Test
    fun `an answer that allows nothing still sends its empty list`() = runTest {
        val question = api("""{"user":"u1","stamp":"s2","isAnswered":true,"offers":[{"name":"sales","server":"crm","tool":"q",""" +
            """"arguments":{"a":1},"params":{"day":{"type":"date","min":"2026-01-01","max":"2026-12-31"}},"kind":"reads"}]}""")
            .answerLiveQuestion("a1", 3, LiveConsentRequest("s1", emptyList()))

        assertThat((requests.single().body as TextContent).text).isEqualTo("""{"stamp":"s1","allow":[]}""")
        assertThat(question.offers.single().params["day"]?.min).isEqualTo(JsonPrimitive("2026-01-01"))
    }
}
