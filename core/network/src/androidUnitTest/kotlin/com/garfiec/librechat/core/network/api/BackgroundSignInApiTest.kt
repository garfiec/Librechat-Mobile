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
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.headers
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BackgroundSignInApiTest {

    @Test
    fun `starting sends only the return path and keeps the attempt's cookie`() = runTest {
        var sent = ""
        val client = HttpClient(
            MockEngine { request ->
                assertThat(request.method).isEqualTo(HttpMethod.Post)
                assertThat(request.url.encodedPath).isEqualTo("/api/background-sign-in")
                sent = request.body.toByteArray().decodeToString()
                respond(
                    """{"url":"https://idp.example.com/authorize?state=s"}""",
                    headers = headers {
                        append(HttpHeaders.ContentType, "application/json")
                        append(
                            HttpHeaders.SetCookie,
                            "background_sign_in=flow; Max-Age=600; Path=/oauth/openid/callback; HttpOnly; Secure; SameSite=Lax",
                        )
                        append(HttpHeaders.SetCookie, "unrelated=1; Path=/")
                    },
                )
            },
        ) {
            install(ContentNegotiation) { json(librechatJson) }
            defaultRequest { contentType(ContentType.Application.Json) }
        }

        val (start, cookies) = BackgroundSignInApi(client).start("/background-sign-in")

        // The server refuses a body with any other field.
        assertThat(sent).isEqualTo("""{"returnTo":"/background-sign-in"}""")
        assertThat(start.url).isEqualTo("https://idp.example.com/authorize?state=s")
        val cookie = cookies.single()
        assertThat(cookie).startsWith("background_sign_in=flow")
        assertThat(cookie).contains("Path=/oauth/openid/callback")
        assertThat(cookie).contains("Secure")
    }
}
