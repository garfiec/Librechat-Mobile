package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.request.DeleteFileEntry
import com.garfiec.librechat.core.model.request.DeleteFilesRequest
import com.garfiec.librechat.core.model.response.DeleteFilesResponse
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileListSortBy
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The three bodies `DELETE /api/files` actually sends.
 *
 * The 204 is the one that bit: the route filters out every entry with a falsy `filepath` and, when
 * nothing survives, answers `res.status(204).json(…)` — on which Express drops the body AND the
 * Content-Type, so ContentNegotiation never engages and a plain `.body<>()` throws. The agent
 * unlink answers 200 with only a `message`, naming no ids at all.
 */
class FilesApiDeleteTest {

    private suspend fun delete(
        status: HttpStatusCode,
        body: String,
        contentType: String? = "application/json",
    ): DeleteFilesResponse {
        val engine = MockEngine {
            respond(
                content = body,
                status = status,
                headers = contentType?.let { headersOf(HttpHeaders.ContentType, it) } ?: headersOf(),
            )
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(librechatJson) }
            // As production does: the REQUEST body is serialized off this, never off the response.
            defaultRequest { contentType(ContentType.Application.Json) }
        }
        return FilesApi(client, librechatJson).deleteFiles(
            DeleteFilesRequest(
                files = listOf(DeleteFileEntry(fileId = "file-1", filepath = "/uploads/u1/file-1")),
            ),
        )
    }

    @Test
    fun `a 204 for a request the route filtered away decodes as nothing deleted`() = runTest {
        val response = delete(HttpStatusCode.NoContent, body = "", contentType = null)

        assertThat(response.deletedFileIds).isEmpty()
        assertThat(response.failedFileIds).isEmpty()
    }

    @Test
    fun `an agent unlink answers 200 with only a message`() = runTest {
        val response = delete(
            HttpStatusCode.OK,
            """{"message":"File associations removed successfully from agent"}""",
        )

        assertThat(response.message).isEqualTo("File associations removed successfully from agent")
        assertThat(response.failedFileIds).isEmpty()
    }

    @Test
    fun `a partial delete reports the file it could not remove`() = runTest {
        val response = delete(
            HttpStatusCode.OK,
            """{"message":"Files deleted successfully","deletedFileIds":["file-1"],"failedFileIds":["file-2"]}""",
        )

        assertThat(response.deletedFileIds).containsExactly("file-1")
        assertThat(response.failedFileIds).containsExactly("file-2")
    }

    private suspend fun page(body: String, onRequest: (String) -> Unit = {}): FileListPage {
        val engine = MockEngine { request ->
            onRequest(request.url.encodedQuery)
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(librechatJson) } }
        return FilesApi(client, librechatJson).getFilesPage(cursor = "c1", sortBy = FileListSortBy.FILENAME, descending = false)
    }

    @Test
    fun `a paged list reads its cursor and asks for the page in the given order`() = runTest {
        var query = ""
        val result = page(
            """{"files":[{"file_id":"f1","filename":"a.txt","filepath":"/a","type":"text/plain","bytes":1}],"nextCursor":"c2","total":3}""",
        ) { query = it }

        assertThat(result.files.map { it.fileId }).containsExactly("f1")
        assertThat(result.nextCursor).isEqualTo("c2")
        assertThat(query).isEqualTo("paged=true&sortBy=filename&sortOrder=asc&cursor=c1")
    }

    @Test
    fun `a server that ignores paging answers the bare array as one last page`() = runTest {
        val result = page("""[{"file_id":"f1","filename":"a.txt","filepath":"/a","type":"text/plain","bytes":1}]""")

        assertThat(result.files.map { it.fileId }).containsExactly("f1")
        assertThat(result.nextCursor).isNull()
    }

    @Test
    fun `the Trash routes send bare file ids and the purge names one file`() = runTest {
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            val body = (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
            requests += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery} $body".trim()
            when {
                request.method.value == "DELETE" ->
                    respond("", HttpStatusCode.NoContent)
                request.method.value == "GET" -> respond(
                    """{"files":[{"file_id":"f1","filename":"a.txt","bytes":1,"type":"text/plain",""" +
                        """"trashedAt":"2026-12-01T00:00:00Z","purgeAfter":"2026-12-31T00:00:00Z"}],"nextCursor":null}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond(
                    """{"changed":["f1"],"failed":["f2"]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(librechatJson) }
            defaultRequest { contentType(ContentType.Application.Json) }
        }
        val api = FilesApi(client, librechatJson)

        val page = api.getTrashPage(cursor = "c1")
        val moved = api.moveToTrash(listOf("f1", "f2"))
        api.restoreFromTrash(listOf("f1"))
        api.purgeTrashedFile("f/1")

        assertThat(page.files.single().purgeAfter).isEqualTo("2026-12-31T00:00:00Z")
        assertThat(moved.failed).containsExactly("f2")
        assertThat(requests).containsExactly(
            "GET /api/files/trash?paged=true&cursor=c1",
            "POST /api/files/trash? {\"fileIds\":[\"f1\",\"f2\"]}",
            "POST /api/files/trash/actions/restore? {\"fileIds\":[\"f1\"]}",
            "DELETE /api/files/trash/f%2F1?",
        ).inOrder()
    }
}
