package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.marketplace.InstallListingRequest
import com.garfiec.librechat.core.model.marketplace.ListingAudience
import com.garfiec.librechat.core.model.marketplace.ListingCardInput
import com.garfiec.librechat.core.model.marketplace.ListingSource
import com.garfiec.librechat.core.model.marketplace.PublishListingRequest
import com.garfiec.librechat.core.model.marketplace.UninstallListingRequest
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

/** Wire shapes of the Marketplace v2 routes (`/api/marketplace`). */
class MarketplaceApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpClient = HttpClient(
        MockEngine { request ->
            requests += request
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json(librechatJson) }
        defaultRequest {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
        }
    }

    private fun HttpRequestData.bodyText(): String =
        (body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

    @Test
    fun `browse sends the kind, the search, the order and mine, and reads the page`() = runTest {
        val api = MarketplaceApi(
            client(
                """{"items":[{"id":"l1","kind":"skill","slug":"writer","state":"published","visibility":"tenant",
                "card":{"name":"Writer","summary":"Drafts","category":"","tags":[]},"author":{"name":"Ana"},
                "installs":3,"promoted":false,"mine":false,"installed":true}],"nextCursor":"c2","truncated":false}""",
            ),
        )
        val page = api.list(kind = "skill", query = "write", sort = "popular", cursor = "c1", mine = true)
        val url = requests.single().url
        assertThat(url.encodedPath).isEqualTo("/api/marketplace/listings")
        assertThat(url.parameters["kind"]).isEqualTo("skill")
        assertThat(url.parameters["q"]).isEqualTo("write")
        assertThat(url.parameters["sort"]).isEqualTo("popular")
        assertThat(url.parameters["cursor"]).isEqualTo("c1")
        assertThat(url.parameters["mine"]).isEqualTo("true")
        assertThat(url.parameters["shared"]).isNull()
        assertThat(page.items.single().installed).isTrue()
        assertThat(page.nextCursor).isEqualTo("c2")
    }

    @Test
    fun `install posts the key, the reviewed version and the dependencies`() = runTest {
        val api = MarketplaceApi(client("""{"installed":true,"state":"pending","updateAvailable":false}"""))
        val result = api.install("l1", InstallListingRequest("k1", "v9", mapOf("d1" to "dv1")))
        val request = requests.single()
        assertThat(request.method).isEqualTo(HttpMethod.Post)
        assertThat(request.url.encodedPath).isEqualTo("/api/marketplace/listings/l1/install")
        assertThat(request.bodyText()).isEqualTo("""{"idempotencyKey":"k1","versionId":"v9","dependencies":{"d1":"dv1"}}""")
        assertThat(result.state).isEqualTo("pending")
    }

    @Test
    fun `uninstall sends its choice in a DELETE body`() = runTest {
        val api = MarketplaceApi(client("""{"ok":true,"copy":"kept"}"""))
        val result = api.uninstall("l1", UninstallListingRequest(deleteCopy = true, targetId = "t1"))
        val request = requests.single()
        assertThat(request.method).isEqualTo(HttpMethod.Delete)
        assertThat(request.bodyText()).isEqualTo("""{"deleteCopy":true,"targetId":"t1"}""")
        assertThat(result.copy).isEqualTo("kept")
    }

    @Test
    fun `a preview is a dry run, and a new version sends no source`() = runTest {
        val api = MarketplaceApi(client("""{"dryRun":true,"digest":"d1","card":{"name":"Writer"},"capabilities":[]}"""))
        val body =
            PublishListingRequest(source = ListingSource("skill", "s1"), card = ListingCardInput(name = "Writer"))
        api.preview(null, body)
        api.preview("l1", body)
        assertThat(requests[0].url.encodedPath).isEqualTo("/api/marketplace/listings")
        assertThat(requests[0].bodyText())
            .isEqualTo("""{"source":{"type":"skill","id":"s1"},"card":{"name":"Writer"},"dryRun":true}""")
        assertThat(requests[1].url.encodedPath).isEqualTo("/api/marketplace/listings/l1/versions")
        assertThat(requests[1].bodyText()).isEqualTo("""{"card":{"name":"Writer"},"dryRun":true}""")
    }

    @Test
    fun `publish never sends dryRun`() = runTest {
        val api = MarketplaceApi(client("""{"listingId":"l1","slug":"writer","versionId":"v1","version":1}"""))
        api.publish(PublishListingRequest(source = ListingSource("skill", "s1"), previewDigest = "d1", dryRun = true))
        assertThat(requests.single().bodyText()).isEqualTo("""{"source":{"type":"skill","id":"s1"},"previewDigest":"d1"}""")
    }

    @Test
    fun `publish sends the audience, and reads whether the listing was shared`() = runTest {
        val answer = """{"listingId":"l1","slug":"writer","versionId":"v1","version":1,"shared":false}"""
        val api = MarketplaceApi(client(answer))
        val result = api.publish(
            PublishListingRequest(
                source = ListingSource("skill", "s1"),
                previewDigest = "d1",
                audience = ListingAudience.TENANT,
            ),
        )
        assertThat(requests.single().bodyText())
            .isEqualTo("""{"source":{"type":"skill","id":"s1"},"previewDigest":"d1","audience":"tenant"}""")
        assertThat(result.shared).isFalse()
    }

    @Test
    fun `a preview says whether publishing goes live, and an older server leaves it out`() = runTest {
        val body = PublishListingRequest(source = ListingSource("skill", "s1"))
        val current = MarketplaceApi(client("""{"dryRun":true,"digest":"d1","published":false,"capabilities":[]}"""))
        assertThat(current.preview(null, body).published).isFalse()
        val older = MarketplaceApi(client("""{"dryRun":true,"digest":"d1","capabilities":[]}"""))
        assertThat(older.preview(null, body).published).isNull()
    }
}
