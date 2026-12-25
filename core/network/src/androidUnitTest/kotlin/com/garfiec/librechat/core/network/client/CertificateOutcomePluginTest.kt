package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.common.result.CertificateRejectedException
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLHandshakeException

class CertificateOutcomePluginTest {

    private val registry = CertificateTrustRegistry(now = { 1L })

    private fun client(failure: Throwable?) =
        client(MockEngine { if (failure != null) throw failure else respond("ok") })

    private fun clientAnswering400(page: String) = client(
        MockEngine { respond(page, HttpStatusCode.BadRequest, headersOf(HttpHeaders.ContentType, "text/html")) },
    )

    private fun client(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = false
        install(CertificateOutcomePlugin) { registry = this@CertificateOutcomePluginTest.registry }
    }

    @Test
    fun `a completed request confirms the chain the handshake showed`() = runTest {
        val chain = listOf(summarizeCertificate(LEAF.encoded)!!)
        registry.presented("chat.example.com", 443, chain, problem = null)

        client(failure = null).get("https://chat.example.com/api/config")

        assertThat(registry.endpoints.value.getValue("chat.example.com:443").lastGood?.chain).isEqualTo(chain)
    }

    @Test
    fun `a rejected certificate is recorded with its cause and the chain the error carried`() = runTest {
        val path = CertificateFactory.getInstance("X.509").generateCertPath(listOf(LEAF))
        val rejection = SSLHandshakeException("handshake").apply {
            initCause(CertificateException(CertPathValidatorException("expired", CertificateExpiredException("expired"), path, 0)))
        }

        val thrown = runCatching { client(rejection).get("https://chat.example.com/api/config") }.exceptionOrNull()

        // Not rewrapped: the error already names its cause.
        assertThat(thrown).isInstanceOf(SSLHandshakeException::class.java)
        val failure = registry.endpoints.value.getValue("chat.example.com:443").failure
        assertThat(failure?.problem).isEqualTo(CertificateProblem.Expired)
        assertThat(failure?.presented?.map { it.subject }).containsExactly("nas.home.lan")
    }

    @Test
    fun `a failure that names no cause takes the platform's verdict on the presented chain`() = runTest {
        registry.presented("chat.example.com", 8443, emptyList(), CertificateProblem.WrongHost)

        val thrown = runCatching {
            client(CertificateRejectedException(problem = null)).get("https://chat.example.com:8443/api/config")
        }.exceptionOrNull()

        assertThat((thrown as CertificateRejectedException).problem).isEqualTo(CertificateProblem.WrongHost)
        assertThat(registry.endpoints.value.getValue("chat.example.com:8443").failure?.problem)
            .isEqualTo(CertificateProblem.WrongHost)
    }

    @Test
    fun `nginx's 400 page for a client certificate is a certificate failure`() = runTest {
        val pages = mapOf(
            "<title>400 No required SSL certificate was sent</title>" to CertificateProblem.ClientCertificateRequired,
            "<title>400 The SSL certificate error</title>" to CertificateProblem.ClientCertificateRejected,
        )
        pages.forEach { (page, problem) ->
            val thrown = runCatching {
                clientAnswering400(page).get("https://chat.example.com/api/config")
            }.exceptionOrNull()

            assertThat((thrown as CertificateRejectedException).problem).isEqualTo(problem)
            assertThat(registry.endpoints.value.getValue("chat.example.com:443").failure?.problem).isEqualTo(problem)
        }
    }

    @Test
    fun `any other 400 page is left for the caller to read`() = runTest {
        val response = clientAnswering400("<h1>Bad Request</h1>").get("https://chat.example.com/api/config")

        assertThat(response.bodyAsText()).isEqualTo("<h1>Bad Request</h1>")
        assertThat(registry.endpoints.value["chat.example.com:443"]?.failure).isNull()
    }

    @Test
    fun `other failures and plain http record nothing`() = runTest {
        runCatching { client(IOException("reset")).get("https://chat.example.com/api/config") }
        client(failure = null).get("http://chat.example.com/api/config")

        assertThat(registry.endpoints.value).isEmpty()
    }

    private companion object {
        val LEAF = CertificateFactory.getInstance("X.509").generateCertificate(
            Base64.getDecoder().decode(
                "MIIB0TCCAXegAwIBAgIUHE8x2WujlQT2Vrz6SlEWX9jrzkkwCgYIKoZIzj0EAwIwKjERMA8GA1UECgwISG9tZSBMYWIxFTATBgNVBAMM" +
                    "DG5hcy5ob21lLmxhbjAeFw0yNjAxMDEwMDAwMDBaFw0yNzAxMDExMjAwMDBaMCoxETAPBgNVBAoMCEhvbWUgTGFiMRUwEwYDVQQDDAxu" +
                    "YXMuaG9tZS5sYW4wWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAQie3IGXOJWq9KZuaLnP99tPVuwBktdh07JgIqytbwOW3pPuJOS06vA" +
                    "fNwtPay1h/Wmbnmeshd5oKmV8ebsD8PZo3sweTAdBgNVHQ4EFgQUk/wS9WBA+uervck3gzZaYU1bMKUwHwYDVR0jBBgwFoAUk/wS9WBA" +
                    "+uervck3gzZaYU1bMKUwKQYDVR0RBCIwIIIMbmFzLmhvbWUubGFuggoqLmhvbWUubGFuhwQKAAAFMAwGA1UdEwEB/wQCMAAwCgYIKoZI" +
                    "zj0EAwIDSAAwRQIgImvUbRFjQToIz1cjj0/S4FH1nC0vmUfnO1vJdwYfUNkCIQDafhQIDeGveFj7YYYgXWHOfDgwv5oiO/6rNVvPJ00rAw==",
            ).inputStream(),
        ) as X509Certificate
    }
}
