package com.garfiec.librechat.core.network.api

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import org.junit.Test

/**
 * The `.sh` upload defect lives on the wire, not in the router.
 *
 * `UploadRoutingTest` pins `uploadMimeType` as a function, which says nothing about what the
 * multipart part carries. A part left with whatever Android's `DocumentsProvider` reported —
 * `text/x-sh`, which upstream lists nowhere — is answered 415 `Unsupported file type: text/x-sh`,
 * so only reading the outgoing body proves the rewrite reaches the header the server reads.
 */
class FilesApiMimeNormalizationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private fun client(engine: MockEngine): HttpClient = HttpClient(engine) {
        install(ContentNegotiation) { json(json) }
    }

    /** See `SkillsApiMultipartTest.renderBody` — a writer coroutine avoids a rendezvous deadlock. */
    private suspend fun renderBody(content: OutgoingContent): String = coroutineScope {
        val writable = content as OutgoingContent.WriteChannelContent
        val channel = writer(Dispatchers.Default) { writable.writeTo(channel) }.channel
        channel.readRemaining().readByteArray().decodeToString()
    }

    private suspend fun uploadWithType(
        type: String,
        conversationId: String? = null,
        isTemporary: Boolean = false,
        filename: String = "deploy.sh",
        executeCode: Boolean = false,
        endpoint: String? = null,
    ): String {
        var body: String? = null
        val engine = MockEngine { request ->
            body = renderBody(request.body)
            respond(
                content = """{"file_id":"f1","filename":"deploy.sh","type":"application/x-sh",""" +
                    """"filepath":"/uploads/deploy.sh","bytes":10}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        FilesApi(client(engine), librechatJson).uploadFile(
            bytes = "#!/bin/sh\n".encodeToByteArray(),
            filename = filename,
            type = type,
            endpoint = endpoint,
            conversationId = conversationId,
            isTemporary = isTemporary,
            executeCode = executeCode,
        )
        return body!!
    }

    @Test
    fun `the android shell-script spelling is rewritten before it reaches the wire`() = runTest {
        val body = uploadWithType("text/x-sh")

        assertThat(body).contains("application/x-sh")
        // The negative half is the one that matters: the raw spelling is what the gate 415s on,
        // and a rewrite that merely ADDED the canonical name somewhere would still fail.
        assertThat(body).doesNotContain("text/x-sh")
    }

    @Test
    fun `an upstream alias is sent exactly as the platform reported it`() = runTest {
        // The server normalises its own alias table on receipt and each entry already clears the
        // upload gate. Rewriting those here would change what the server records for no reason —
        // and would quietly turn a mirrored table into a client-side behaviour.
        val body = uploadWithType("application/x-zip-compressed")

        assertThat(body).contains("application/x-zip-compressed")
        assertThat(body).doesNotContain("application/zip\r")
    }

    @Test
    fun `an ordinary type passes through untouched`() = runTest {
        val body = uploadWithType("text/markdown")

        assertThat(body).contains("text/markdown")
    }

    @Test
    fun `the part's filename is percent-encoded for the server's decodeURIComponent`() = runTest {
        val body = uploadWithType("application/pdf", filename = "50% off \"Größe\" 日本.pdf")

        assertThat(body).contains(
            "filename=\"50%25%20off%20%22Gr%C3%B6%C3%9Fe%22%20%E6%97%A5%E6%9C%AC.pdf\"",
        )
    }

    @Test
    fun `the file part follows the fields the upload gate reads`() = runTest {
        val body = uploadWithType("text/plain", endpoint = "agents")

        val partName = { name: String -> Regex("(?<!file)name=\"?$name\"?(?!\\w)") }
        val endpointIdx = partName("endpoint").find(body)?.range?.first ?: -1
        val fileIdx = partName("file").find(body)?.range?.first ?: -1
        assertThat(endpointIdx).isAtLeast(0)
        assertThat(fileIdx).isAtLeast(0)
        assertWithMessage("endpoint part must precede the file part").that(endpointIdx).isLessThan(fileIdx)
        assertWithMessage("the file part must be the last part")
            .that(Regex("(?<!file)name=").find(body, fileIdx + 1)).isNull()
    }

    @Test
    fun `a temporary chat upload carries isTemporary and the conversation id`() = runTest {
        val body = uploadWithType("text/plain", conversationId = "convo-1", isTemporary = true)

        assertThat(body).containsMatch("name=\"?conversationId\"?\r\n(?:[^\r\n]+\r\n)*\r\nconvo-1\r\n")
        assertThat(body).containsMatch("name=\"?isTemporary\"?\r\n(?:[^\r\n]+\r\n)*\r\ntrue\r\n")
    }

    @Test
    fun `an upload outside a chat sends neither retention field`() = runTest {
        val body = uploadWithType("text/plain")

        assertThat(body).doesNotContain("conversationId")
        assertThat(body).doesNotContain("isTemporary")
        assertThat(body).doesNotContain("execute_code")
    }

    @Test
    fun `an upload with the code interpreter on says execute_code once`() = runTest {
        val body = uploadWithType("text/csv", executeCode = true)

        assertThat(body).containsMatch("name=\"?execute_code\"?\r\n(?:[^\r\n]+\r\n)*\r\ntrue\r\n")
        assertThat(Regex("execute_code").findAll(body).count()).isEqualTo(1)
    }

    @Test
    fun `the upload log never carries the file name or the server filepath`() = runTest {
        val logged = mutableListOf<String>()
        val previousWriters = Logger.config.logWriterList
        Logger.setLogWriters(
            object : LogWriter() {
                override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                    logged += message
                }
            },
        )
        try {
            val engine = MockEngine {
                respond(
                    content = """{"file_id":"f1","filename":"Tax return 2025.pdf","type":"application/pdf",""" +
                        """"filepath":"/uploads/u1/f1__Tax return 2025.pdf","bytes":3}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            FilesApi(client(engine), librechatJson).uploadFile(
                bytes = "pdf".encodeToByteArray(),
                filename = "Tax return 2025.pdf",
                type = "application/pdf",
            )

            assertThat(logged.filter { it.startsWith("uploadFile") }).hasSize(2)
            assertThat(logged.joinToString("\n")).doesNotContain("Tax return")
        } finally {
            Logger.setLogWriters(previousWriters)
        }
    }
}
