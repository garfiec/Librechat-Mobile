package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.skills.GitHubSkillImport
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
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
 * Exercises the multipart encoding of the skill upload + import endpoints — the
 * one untested area of the file feature, and exactly where wire bugs hide
 * (part names, filename quoting, Content-Type, the relativePath form field).
 * Reads the actual outgoing multipart body via a MockEngine.
 */
class SkillsApiMultipartTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private fun client(engine: MockEngine): HttpClient = HttpClient(engine) {
        install(ContentNegotiation) { json(json) }
    }

    /** Renders a request's MultiPartFormDataContent body to bytes for assertions.
     *  A `writer` coroutine drives WriteChannelContent.writeTo into a channel we
     *  then drain — avoids a rendezvous deadlock between fill and read. */
    private suspend fun renderBody(content: OutgoingContent): String = coroutineScope {
        val writable = content as OutgoingContent.WriteChannelContent
        val channel = writer(Dispatchers.Default) { writable.writeTo(channel) }.channel
        channel.readRemaining().readByteArray().decodeToString()
    }

    private val skillJson = """{"_id":"sk-1","name":"n","description":"d","version":1,"fileCount":0}"""

    @Test
    fun `uploadSkillFile posts multipart with file part and relativePath form field`() = runTest {
        var method: HttpMethod? = null
        var path: String? = null
        var body: String? = null
        val engine = MockEngine { request ->
            method = request.method
            path = request.url.encodedPath
            body = renderBody(request.body)
            respond(
                content = """{"_id":"f1","relativePath":"notes.md","bytes":3}""",
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        val result = SkillsApi(client(engine)).uploadSkillFile(
            skillId = "sk-1",
            relativePath = "notes.md",
            bytes = "abc".encodeToByteArray(),
            filename = "notes.md",
            mimeType = "text/markdown",
        )

        assertThat(method).isEqualTo(HttpMethod.Post)
        assertThat(path).isEqualTo("/api/skills/sk-1/files")
        // The file part carries the filename + declared content type.
        assertThat(body).contains("filename=\"notes.md\"")
        assertThat(body).contains("text/markdown")
        // The relativePath form field is present with its value. Ktor may render the
        // Content-Disposition param name with or without RFC-7578 quotes across versions.
        assertThat(body).containsMatch("name=\"?relativePath\"?")
        assertThat(body).contains("notes.md")
        assertThat(result.relativePath).isEqualTo("notes.md")
    }

    @Test
    fun `importSkill posts multipart file to the import endpoint`() = runTest {
        var method: HttpMethod? = null
        var path: String? = null
        var body: String? = null
        val engine = MockEngine { request ->
            method = request.method
            path = request.url.encodedPath
            body = renderBody(request.body)
            respond(
                content = skillJson,
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        val result = SkillsApi(client(engine)).importSkill(
            bytes = "PK".encodeToByteArray(),
            filename = "pack.zip",
            mimeType = "application/zip",
        )

        assertThat(method).isEqualTo(HttpMethod.Post)
        assertThat(path).isEqualTo("/api/skills/import")
        assertThat(body).contains("filename=\"pack.zip\"")
        assertThat(body).contains("application/zip")
        assertThat(result.id).isEqualTo("sk-1")
    }

    @Test
    fun `importSkill sends a non-ASCII filename as raw UTF-8, not percent-encoded`() = runTest {
        // Skills routes read the name as UTF-8 with no decode step, unlike `/api/files`.
        var body: String? = null
        val engine = MockEngine { request ->
            body = renderBody(request.body)
            respond(
                content = skillJson,
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        SkillsApi(client(engine)).importSkill(
            bytes = "PK".encodeToByteArray(),
            filename = "Größe 50%.zip",
            mimeType = "application/zip",
        )

        assertThat(body).contains("filename=\"Größe 50%.zip\"")
    }

    @Test
    fun `getSkillFileContent encodes a nested relativePath into the path`() = runTest {
        var path: String? = null
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            respond(
                content = """{"relativePath":"dir/a.txt","mimeType":"text/plain","isBinary":false,"bytes":1}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        SkillsApi(client(engine)).getSkillFileContent("sk-1", "dir/a.txt")
        // The relativePath is a single encoded path part — the slash is escaped.
        assertThat(path).contains("/api/skills/sk-1/files/")
        assertThat(path).contains("dir%2Fa.txt")
    }

    @Test
    fun `getSkillFileRaw asks for raw bytes on the encoded file path and returns them untouched`() = runTest {
        var path: String? = null
        var raw: String? = null
        // A PNG signature: not valid UTF-8, so a text decode anywhere on the way would mangle it.
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            raw = request.url.parameters["raw"]
            respond(
                content = png,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "image/png"),
            )
        }

        val bytes = SkillsApi(client(engine)).getSkillFileRaw("sk-1", "img/logo.png")

        assertThat(path).isEqualTo("/api/skills/sk-1/files/img%2Flogo.png")
        assertThat(raw).isEqualTo("true")
        assertThat(bytes).isEqualTo(png)
    }

    @Test
    fun `getSkillFileRawPrefix reads no more than asked of a larger file`() = runTest {
        var raw: String? = null
        val log = ByteArray(8 * 1024) { 0x61 }
        val engine = MockEngine { request ->
            raw = request.url.parameters["raw"]
            respond(content = log, status = HttpStatusCode.OK, headers = headersOf(HttpHeaders.ContentType, "text/plain"))
        }

        val prefix = SkillsApi(client(engine)).getSkillFileRawPrefix("sk-1", "logs/run.log", maxBytes = 1025)

        assertThat(raw).isEqualTo("true")
        assertThat(prefix.size).isEqualTo(1025)
    }

    @Test
    fun `getSkillFileRawPrefix returns a shorter file whole`() = runTest {
        val engine = MockEngine {
            respond(content = "short".encodeToByteArray(), status = HttpStatusCode.OK)
        }

        val prefix = SkillsApi(client(engine)).getSkillFileRawPrefix("sk-1", "a.txt", maxBytes = 1025)

        assertThat(prefix.decodeToString()).isEqualTo("short")
    }

    @Test
    fun `importGitHubSkill sends the source and reads either choices or the installed skill`() = runTest {
        val bodies = mutableListOf<String>()
        val engine = MockEngine { request ->
            bodies += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val answer = if (bodies.size == 1) {
                """{"commit":"abc","choices":[{"path":"","name":"root"},{"path":"skills/pdf","name":"pdf"}]}"""
            } else {
                skillJson
            }
            respond(answer, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val api = SkillsApi(client(engine))

        val first = api.importGitHubSkill("owner/repo", selection = null, commit = null)
        val choices = (first as GitHubSkillImport.Choose).choices
        assertThat(choices.choices.map { it.name }).containsExactly("root", "pdf").inOrder()
        val second = api.importGitHubSkill("owner/repo", choices.choices[1], choices.commit)

        assertThat((second as GitHubSkillImport.Installed).skill.id).isEqualTo("sk-1")
        assertThat(bodies[0]).isEqualTo("""{"source":"owner/repo"}""")
        assertThat(bodies[1]).isEqualTo("""{"source":"owner/repo","selection":{"commit":"abc","path":"skills/pdf"}}""")
    }
}
